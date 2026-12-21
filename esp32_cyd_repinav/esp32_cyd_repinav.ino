/*
 * ============================================================================
 *  RepiNav Live Map Receiver — ESP32-2432S028 ("CYD" 2.8" ILI9341)
 * ============================================================================
 *  Tính năng:
 *   1. Quảng bá Bluetooth LE (BLE) tên "RepiNav-ESP32" để app RepiNav trên
 *      điện thoại tìm, gửi tên + mật khẩu Wi-Fi Hotspot phát từ điện thoại,
 *      và TỰ ĐỘNG nhận IP của ESP32.
 *   2. Lưu SSID / mật khẩu Wi-Fi Hotspot vào bộ nhớ NVS (Preferences),
 *      tự động kết nối lại ở các lần bật sau.
 *   3. Chạy máy chủ HTTP (cổng 8080) nhận trực tiếp khung hình Live Map JPEG:
 *        - GET  /ping   -> trả thông tin thiết bị & độ phân giải (HTTP 200)
 *        - POST /frame  -> nhận JPEG thô 240x320 hoặc 320x240, tự xoay màn hình
 *                          và giải mã trực tiếp lên TFT ILI9341 bằng TJpg_Decoder
 *   4. Đèn RGB trạng thái (active-LOW trên bo CYD):
 *        - Xanh dương : Đang chờ cấu hình Wi-Fi qua Bluetooth
 *        - Vàng       : Đang kết nối tới Wi-Fi Hotspot điện thoại
 *        - Xanh lá    : Sẵn sàng / đang nhận Live Map
 *        - Đỏ         : Lỗi kết nối Wi-Fi / lỗi bộ nhớ
 *   5. Nút BOOT (GPIO 0):
 *        - Nhấn ngắn  : Đổi hướng màn hình (Dọc <-> Ngang)
 *        - Giữ >= 3s  : Xóa Wi-Fi đã lưu để cấu hình lại qua Bluetooth
 *
 *  CẤU HÌNH ARDUINO IDE (BẮT BUỘC):
 *   - Board            : ESP32 Dev Module
 *   - Partition Scheme : Huge APP (3MB No OTA / 1MB SPIFFS)
 *   - Thư viện cần cài :
 *       1) TFT_eSPI     (by Bodmer)
 *       2) TJpg_Decoder (by Bodmer)
 *
 *  CHÂN TFT_eSPI CHO ESP32-2432S028 (sửa trong Libraries/TFT_eSPI/User_Setup.h):
 *   #define ILI9341_2_DRIVER   // (nếu bản CYD dùng ST7789 thì bật ST7789_DRIVER)
 *   #define TFT_WIDTH  240
 *   #define TFT_HEIGHT 320
 *   #define TFT_MISO 12
 *   #define TFT_MOSI 13
 *   #define TFT_SCLK 14
 *   #define TFT_CS   15
 *   #define TFT_DC    2
 *   #define TFT_RST  -1
 *   #define TFT_BL   21
 *   #define TFT_BACKLIGHT_ON HIGH
 *   #define USE_HSPI_PORT
 *   #define SPI_FREQUENCY  55000000
 *   #define SPI_READ_FREQUENCY 20000000
 * ============================================================================
 */

#include <Arduino.h>
#include <WiFi.h>
#include <Preferences.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include <TFT_eSPI.h>
#include <TJpg_Decoder.h>

// ------------------------- TÙY CHỌN MẶC ĐỊNH -------------------------------
// Có thể điền sẵn Hotspot điện thoại tại đây, hoặc để trống để gửi từ app qua BLE.
#define DEFAULT_WIFI_SSID ""
#define DEFAULT_WIFI_PASS ""

static const uint16_t HTTP_PORT = 8080;
static const char* BLE_DEVICE_NAME = "RepiNav-ESP32";

// UUID đồng bộ với Esp32BleProvisioner.kt trong APK
#define SERVICE_UUID     "7b9a0001-3f2a-4c1b-9e8d-1a2b3c4d5e6f"
#define CHAR_WIFI_CFG    "7b9a0002-3f2a-4c1b-9e8d-1a2b3c4d5e6f" // Write: "SSID\nPASSWORD"
#define CHAR_STATUS_IP   "7b9a0003-3f2a-4c1b-9e8d-1a2b3c4d5e6f" // Read + Notify: "CONNECTED|ip|8080"
#define CHAR_CTRL        "7b9a0004-3f2a-4c1b-9e8d-1a2b3c4d5e6f" // Write: "ROT:0/1", "BL:30..255", "CLEAR_WIFI", "PING"

// Phần cứng ESP32-2432S028 (CYD)
static const int PIN_TFT_BL  = 21;
static const int PIN_LED_R   = 4;
static const int PIN_LED_G   = 16;
static const int PIN_LED_B   = 17;
static const int PIN_BTN_BOOT = 0;

// Bộ đệm JPEG dùng lại (tránh phân mảnh RAM khi chạy đồng thời Wi-Fi + BLE)
static const size_t MAX_JPEG_SIZE = 40 * 1024;
static const size_t FALLBACK_JPEG_SIZE = 28 * 1024;

// ------------------------- BIẾN TOÀN CỤC -----------------------------------
TFT_eSPI tft = TFT_eSPI();
WiFiServer httpServer(HTTP_PORT);
Preferences prefs;

BLEServer* gBleServer = nullptr;
BLECharacteristic* gStatusChar = nullptr;
volatile bool gBleClientConnected = false;

uint8_t* gJpegBuf = nullptr;
size_t gJpegCap = 0;

String gWifiSsid = "";
String gWifiPass = "";
volatile bool gPendingWifiConnect = false;
volatile bool gPendingClearWifi = false;
volatile bool gPendingRedrawStatus = true;
volatile bool gPendingStatusNotify = false;
volatile bool gPendingRestartBleAdv = false;

uint8_t gRotation = 0;       // 0 = dọc 240x320, 1 = ngang 320x240
uint8_t gBrightness = 230;   // 30..255
uint32_t gFramesReceived = 0;
uint32_t gLastFrameAtMs = 0;
bool gShowingLiveFrame = false;

String gLastStatusText = "IDLE||8080";
unsigned long gWifiConnectStartedMs = 0;
bool gWifiConnecting = false;
bool gWifiWasConnected = false;
unsigned long gBootBtnDownMs = 0;
bool gBootBtnPressed = false;
unsigned long gLastReconnectAttemptMs = 0;
unsigned long gLastUiRefreshMs = 0;

portMUX_TYPE gCfgMux = portMUX_INITIALIZER_UNLOCKED;

// ------------------------- HÀM TIỆN ÍCH ------------------------------------
void setRgbLed(bool r, bool g, bool b) {
  // LED RGB trên CYD đấu active-LOW
  digitalWrite(PIN_LED_R, r ? LOW : HIGH);
  digitalWrite(PIN_LED_G, g ? LOW : HIGH);
  digitalWrite(PIN_LED_B, b ? LOW : HIGH);
}

void applyBacklight() {
  uint8_t level = constrain(gBrightness, 30, 255);
  analogWrite(PIN_TFT_BL, level);
}

void applyRotation(uint8_t rot) {
  uint8_t target = (rot == 1) ? 1 : 0;
  if (gRotation != target) {
    gRotation = target;
    tft.setRotation(gRotation);
    prefs.begin("repinav", false);
    prefs.putUChar("rot", gRotation);
    prefs.end();
    gPendingRedrawStatus = true;
  }
}

void updateStatusPayload(const String& state, const String& detail) {
  String payload = state + "|" + detail + "|" + String(HTTP_PORT);
  portENTER_CRITICAL(&gCfgMux);
  gLastStatusText = payload;
  gPendingStatusNotify = true;
  portEXIT_CRITICAL(&gCfgMux);
}

void flushBleStatusIfNeeded() {
  bool shouldNotify = false;
  String payload;
  portENTER_CRITICAL(&gCfgMux);
  if (gPendingStatusNotify) {
    shouldNotify = true;
    payload = gLastStatusText;
    gPendingStatusNotify = false;
  }
  portEXIT_CRITICAL(&gCfgMux);

  if (shouldNotify && gStatusChar != nullptr) {
    gStatusChar->setValue(payload.c_str());
    if (gBleClientConnected) {
      gStatusChar->notify();
    }
  }
}

// Callback vẽ block JPEG của TJpg_Decoder trực tiếp ra TFT
bool tftOutput(int16_t x, int16_t y, uint16_t w, uint16_t h, uint16_t* bitmap) {
  if (y >= tft.height() || x >= tft.width()) return false;
  tft.pushImage(x, y, w, h, bitmap);
  return true;
}

void drawStatusScreen() {
  int W = tft.width();
  int H = tft.height();
  bool landscape = (W > H);

  tft.fillScreen(0x0843); // Nền xanh đen đậm
  tft.fillRect(0, 0, W, landscape ? 40 : 48, 0x0B2E);
  tft.fillRect(0, landscape ? 38 : 46, W, 3, 0x05BF); // Đường kẻ cyan

  tft.setTextDatum(MC_DATUM);
  tft.setTextColor(TFT_WHITE, 0x0B2E);
  tft.drawString("RepiNav ESP32-CYD", W / 2, landscape ? 20 : 24, 4);

  int y = landscape ? 56 : 70;
  int step = landscape ? 26 : 30;
  int pad = 12;

  tft.setTextDatum(TL_DATUM);
  tft.setTextColor(0x9E7F, 0x0843);
  tft.drawString("Bluetooth (BLE):", pad, y, 2);
  tft.setTextColor(gBleClientConnected ? TFT_GREEN : TFT_CYAN, 0x0843);
  tft.drawString(String(BLE_DEVICE_NAME) + (gBleClientConnected ? " [OK]" : " [Cho]"), pad + 112, y, 2);

  y += step;
  tft.setTextColor(0x9E7F, 0x0843);
  tft.drawString("Wi-Fi Hotspot:", pad, y, 2);
  String ssidLabel = gWifiSsid.length() > 0 ? gWifiSsid : "(Chua cai dat)";
  if (ssidLabel.length() > 16) ssidLabel = ssidLabel.substring(0, 15) + "..";
  tft.setTextColor(TFT_WHITE, 0x0843);
  tft.drawString(ssidLabel, pad + 104, y, 2);

  y += step;
  if (WiFi.status() == WL_CONNECTED) {
    setRgbLed(false, true, false); // Xanh lá
    tft.setTextColor(TFT_GREEN, 0x0843);
    tft.drawString("Trang thai: DA KET NOI WI-FI", pad, y, 2);

    y += step + 6;
    tft.fillRoundRect(pad, y, W - pad * 2, landscape ? 48 : 58, 8, 0x10A6);
    tft.drawRoundRect(pad, y, W - pad * 2, landscape ? 48 : 58, 8, TFT_GREEN);
    tft.setTextDatum(MC_DATUM);
    tft.setTextColor(0xFFE0, 0x10A6);
    String url = "http://" + WiFi.localIP().toString() + ":" + String(HTTP_PORT);
    tft.drawString(url, W / 2, y + (landscape ? 18 : 22), 2);
    tft.setTextColor(TFT_SILVER, 0x10A6);
    tft.drawString("Cho khung hinh Live Map...", W / 2, y + (landscape ? 35 : 42), 1);
  } else if (gWifiConnecting) {
    setRgbLed(true, true, false); // Vàng
    tft.setTextColor(TFT_YELLOW, 0x0843);
    tft.drawString("Trang thai: Dang ket noi...", pad, y, 2);
  } else {
    setRgbLed(false, false, true); // Xanh dương
    tft.setTextColor(TFT_ORANGE, 0x0843);
    tft.drawString("Mo app RepiNav > Thiet bi", pad, y, 2);
    y += 22;
    tft.setTextColor(TFT_SILVER, 0x0843);
    tft.drawString("Gui ten/mat khau Hotspot qua BLE", pad, y, 2);
  }

  // Thanh chân trang: bộ nhớ & số khung hình
  tft.setTextDatum(BC_DATUM);
  tft.setTextColor(0x7BEF, 0x0843);
  String footer = "Heap: " + String(ESP.getFreeHeap() / 1024) + "KB | Frames: " + String(gFramesReceived) +
                  " | " + (gRotation == 1 ? "320x240" : "240x320");
  tft.drawString(footer, W / 2, H - 8, 1);
}

// ------------------------- XỬ LÝ BLUETOOTH (BLE) ---------------------------
class ServerCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer*) override {
    gBleClientConnected = true;
    gPendingRedrawStatus = true;
    gPendingStatusNotify = true;
  }

  void onDisconnect(BLEServer*) override {
    gBleClientConnected = false;
    gPendingRestartBleAdv = true;
    gPendingRedrawStatus = true;
  }
};

class WifiConfigCallbacks : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* pChar) override {
    String raw = pChar->getValue().c_str();
    raw.trim();
    if (raw.length() == 0) return;

    int nl = raw.indexOf('\n');
    String ssid;
    String pass;
    if (nl >= 0) {
      ssid = raw.substring(0, nl);
      pass = raw.substring(nl + 1);
    } else {
      ssid = raw;
      pass = "";
    }
    ssid.trim();
    // Không trim password nếu user cố ý có khoảng trắng cuối, chỉ bỏ \r
    pass.replace("\r", "");

    if (ssid.length() == 0) return;

    portENTER_CRITICAL(&gCfgMux);
    gWifiSsid = ssid;
    gWifiPass = pass;
    gPendingWifiConnect = true;
    portEXIT_CRITICAL(&gCfgMux);
  }
};

class CtrlCallbacks : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* pChar) override {
    String cmd = pChar->getValue().c_str();
    cmd.trim();
    if (cmd == "ROT:0") {
      applyRotation(0);
    } else if (cmd == "ROT:1") {
      applyRotation(1);
    } else if (cmd.startsWith("BL:")) {
      int v = cmd.substring(3).toInt();
      gBrightness = constrain(v, 30, 255);
      applyBacklight();
      prefs.begin("repinav", false);
      prefs.putUChar("bl", gBrightness);
      prefs.end();
    } else if (cmd == "CLEAR_WIFI") {
      portENTER_CRITICAL(&gCfgMux);
      gPendingClearWifi = true;
      portEXIT_CRITICAL(&gCfgMux);
    } else if (cmd == "PING") {
      if (WiFi.status() == WL_CONNECTED) {
        updateStatusPayload("CONNECTED", WiFi.localIP().toString());
      } else if (gWifiConnecting) {
        updateStatusPayload("CONNECTING", gWifiSsid);
      } else {
        updateStatusPayload("IDLE", "");
      }
    }
  }
};

void startBleProvisioning() {
  BLEDevice::init(BLE_DEVICE_NAME);
  BLEDevice::setMTU(185);

  gBleServer = BLEDevice::createServer();
  gBleServer->setCallbacks(new ServerCallbacks());

  BLEService* service = gBleServer->createService(SERVICE_UUID);

  BLECharacteristic* wifiChar = service->createCharacteristic(
    CHAR_WIFI_CFG,
    BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR
  );
  wifiChar->setCallbacks(new WifiConfigCallbacks());

  gStatusChar = service->createCharacteristic(
    CHAR_STATUS_IP,
    BLECharacteristic::PROPERTY_READ | BLECharacteristic::PROPERTY_NOTIFY
  );
  gStatusChar->addDescriptor(new BLE2902());
  gStatusChar->setValue(gLastStatusText.c_str());

  BLECharacteristic* ctrlChar = service->createCharacteristic(
    CHAR_CTRL,
    BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR
  );
  ctrlChar->setCallbacks(new CtrlCallbacks());

  service->start();

  BLEAdvertising* advertising = BLEDevice::getAdvertising();
  advertising->addServiceUUID(SERVICE_UUID);
  advertising->setScanResponse(true);
  advertising->setMinPreferred(0x06);
  advertising->setMinPreferred(0x12);
  BLEDevice::startAdvertising();
  Serial.println("[BLE] Dang quang ba: RepiNav-ESP32");
}

// ------------------------- XỬ LÝ WI-FI HOTSPOT -----------------------------
void saveWifiCredentials(const String& ssid, const String& pass) {
  prefs.begin("repinav", false);
  prefs.putString("ssid", ssid);
  prefs.putString("pass", pass);
  prefs.end();
}

void clearWifiCredentials() {
  prefs.begin("repinav", false);
  prefs.remove("ssid");
  prefs.remove("pass");
  prefs.end();
  gWifiSsid = "";
  gWifiPass = "";
  gWifiConnecting = false;
  gWifiWasConnected = false;
  gShowingLiveFrame = false;
  WiFi.disconnect(true);
  updateStatusPayload("IDLE", "");
  gPendingRedrawStatus = true;
  Serial.println("[WiFi] Da xoa thong tin Wi-Fi da luu.");
}

void connectToPhoneHotspot(const String& ssid, const String& pass, bool saveToNvs) {
  if (ssid.length() == 0) return;
  if (saveToNvs) saveWifiCredentials(ssid, pass);

  Serial.printf("[WiFi] Ket noi hotspot: %s\n", ssid.c_str());
  WiFi.mode(WIFI_STA);
  WiFi.setSleep(false); // Giảm độ trễ khi nhận khung hình liên tục
  WiFi.disconnect(false);
  delay(80);
  if (pass.length() > 0) {
    WiFi.begin(ssid.c_str(), pass.c_str());
  } else {
    WiFi.begin(ssid.c_str());
  }
  gWifiConnecting = true;
  gWifiWasConnected = false;
  gWifiConnectStartedMs = millis();
  gShowingLiveFrame = false;
  updateStatusPayload("CONNECTING", ssid);
  gPendingRedrawStatus = true;
}

void tickWifiState() {
  wl_status_t st = WiFi.status();
  if (st == WL_CONNECTED) {
    if (!gWifiWasConnected) {
      gWifiWasConnected = true;
      gWifiConnecting = false;
      String ipStr = WiFi.localIP().toString();
      Serial.printf("[WiFi] Da ket noi! IP: %s:%u\n", ipStr.c_str(), HTTP_PORT);
      httpServer.begin();
      updateStatusPayload("CONNECTED", ipStr);
      if (!gShowingLiveFrame) gPendingRedrawStatus = true;
    }
  } else {
    if (gWifiWasConnected) {
      gWifiWasConnected = false;
      gShowingLiveFrame = false;
      gLastReconnectAttemptMs = millis();
      updateStatusPayload("FAILED", gWifiSsid);
      gPendingRedrawStatus = true;
      Serial.println("[WiFi] Mat ket noi Hotspot!");
    } else if (gWifiConnecting && (millis() - gWifiConnectStartedMs > 18000UL)) {
      gWifiConnecting = false;
      gLastReconnectAttemptMs = millis();
      updateStatusPayload("FAILED", gWifiSsid);
      gPendingRedrawStatus = true;
      Serial.println("[WiFi] Qua thoi gian ket noi Hotspot.");
    } else if (!gWifiConnecting && gWifiSsid.length() > 0 && (millis() - gLastReconnectAttemptMs > 12000UL)) {
      // Tự thử kết nối lại hotspot điện thoại mỗi 12s nếu mất sóng
      gLastReconnectAttemptMs = millis();
      connectToPhoneHotspot(gWifiSsid, gWifiPass, false);
    }
  }
}

// ------------------------- MÁY CHỦ HTTP RAW (8080) -------------------------
void sendHttpResponse(WiFiClient& client, int code, const char* statusText, const String& body) {
  client.print("HTTP/1.1 ");
  client.print(code);
  client.print(' ');
  client.print(statusText);
  client.print("\r\nContent-Type: text/plain; charset=utf-8\r\n");
  client.print("Connection: close\r\nContent-Length: ");
  client.print(body.length());
  client.print("\r\n\r\n");
  if (body.length() > 0) client.print(body);
  client.flush();
}

size_t readExactBytes(WiFiClient& client, uint8_t* dst, size_t expectedLen, uint32_t timeoutMs) {
  size_t total = 0;
  unsigned long deadline = millis() + timeoutMs;
  while (total < expectedLen && millis() < deadline) {
    int avail = client.available();
    if (avail > 0) {
      size_t toRead = min((size_t)avail, expectedLen - total);
      int got = client.read(dst + total, toRead);
      if (got > 0) {
        total += got;
        deadline = millis() + timeoutMs;
      }
    } else if (!client.connected()) {
      break;
    } else {
      delay(1);
    }
  }
  return total;
}

void handleHttpClients() {
  WiFiClient client = httpServer.available();
  if (!client) return;

  client.setNoDelay(true);
  client.setTimeout(2500);

  // Đọc dòng request đầu tiên: ví dụ "POST /frame HTTP/1.1"
  String reqLine = client.readStringUntil('\n');
  reqLine.trim();
  if (reqLine.length() == 0) {
    client.stop();
    return;
  }

  int sp1 = reqLine.indexOf(' ');
  int sp2 = (sp1 >= 0) ? reqLine.indexOf(' ', sp1 + 1) : -1;
  String method = (sp1 > 0) ? reqLine.substring(0, sp1) : "";
  String path = (sp1 > 0 && sp2 > sp1) ? reqLine.substring(sp1 + 1, sp2) : "";

  size_t contentLength = 0;
  bool isChunked = false;

  // Đọc HTTP headers
  while (client.connected()) {
    String h = client.readStringUntil('\n');
    h.trim();
    if (h.length() == 0) break;

    String lower = h;
    lower.toLowerCase();
    if (lower.startsWith("content-length:")) {
      contentLength = (size_t)h.substring(15).toInt();
    } else if (lower.startsWith("transfer-encoding:") && lower.indexOf("chunked") >= 0) {
      isChunked = true;
    }
  }

  if (method == "GET" && path.startsWith("/ping")) {
    String info = "RepiNav-CYD " + WiFi.localIP().toString() + " " +
                  String(tft.width()) + "x" + String(tft.height());
    sendHttpResponse(client, 200, "OK", info);
    client.stop();
    return;
  }

  if (method == "POST" && path.startsWith("/frame")) {
    if (gJpegBuf == nullptr || gJpegCap == 0) {
      sendHttpResponse(client, 500, "Internal Server Error", "NO_BUF");
      client.stop();
      return;
    }

    size_t received = 0;
    if (isChunked) {
      // Dự phòng nếu client dùng chunked encoding
      while (client.connected()) {
        String sizeLine = client.readStringUntil('\n');
        sizeLine.trim();
        if (sizeLine.length() == 0) break;
        size_t chunkLen = (size_t)strtoul(sizeLine.c_str(), nullptr, 16);
        if (chunkLen == 0) break;
        if (received + chunkLen > gJpegCap) {
          sendHttpResponse(client, 413, "Payload Too Large", "FRAME_TOO_BIG");
          client.stop();
          return;
        }
        size_t got = readExactBytes(client, gJpegBuf + received, chunkLen, 2000);
        received += got;
        client.readStringUntil('\n'); // bỏ CRLF cuối chunk
      }
    } else {
      if (contentLength == 0) {
        sendHttpResponse(client, 400, "Bad Request", "EMPTY_FRAME");
        client.stop();
        return;
      }
      if (contentLength > gJpegCap) {
        sendHttpResponse(client, 413, "Payload Too Large", "FRAME_TOO_BIG");
        client.stop();
        return;
      }
      received = readExactBytes(client, gJpegBuf, contentLength, 2500);
    }

    if (received < 128) {
      sendHttpResponse(client, 400, "Bad Request", "INCOMPLETE_FRAME");
      client.stop();
      return;
    }

    // Tự động xoay màn hình theo kích thước ảnh JPEG (240x320 dọc hoặc 320x240 ngang)
    uint16_t jw = 0, jh = 0;
    if (TJpgDec.getJpgSize(&jw, &jh, gJpegBuf, received) == JDR_OK) {
      uint8_t wantRot = (jw > jh) ? 1 : 0;
      if (wantRot != gRotation) {
        gRotation = wantRot;
        tft.setRotation(gRotation);
      }
    }

    JRESULT res = TJpgDec.drawJpg(0, 0, gJpegBuf, received);
    if (res == JDR_OK) {
      gFramesReceived++;
      gLastFrameAtMs = millis();
      gShowingLiveFrame = true;
      setRgbLed(false, true, false);
      sendHttpResponse(client, 200, "OK", "OK");
    } else {
      sendHttpResponse(client, 422, "Unprocessable Entity", "JPG_ERR_" + String((int)res));
    }
    client.stop();
    return;
  }

  sendHttpResponse(client, 404, "Not Found", "NOT_FOUND");
  client.stop();
}

// ------------------------- NÚT BOOT (GPIO 0) -------------------------------
void tickBootButton() {
  bool pressed = (digitalRead(PIN_BTN_BOOT) == LOW);
  if (pressed && !gBootBtnPressed) {
    gBootBtnPressed = true;
    gBootBtnDownMs = millis();
  } else if (!pressed && gBootBtnPressed) {
    unsigned long heldMs = millis() - gBootBtnDownMs;
    gBootBtnPressed = false;
    if (heldMs >= 3000UL) {
      clearWifiCredentials();
    } else if (heldMs >= 50UL) {
      applyRotation(gRotation == 0 ? 1 : 0);
    }
  }
}

// ------------------------- SETUP & LOOP ------------------------------------
void setup() {
  Serial.begin(115200);
  delay(150);

  pinMode(PIN_LED_R, OUTPUT);
  pinMode(PIN_LED_G, OUTPUT);
  pinMode(PIN_LED_B, OUTPUT);
  pinMode(PIN_BTN_BOOT, INPUT_PULLUP);
  pinMode(PIN_TFT_BL, OUTPUT);
  setRgbLed(false, false, true);

  // Đọc cấu hình đã lưu
  prefs.begin("repinav", true);
  gWifiSsid = prefs.getString("ssid", DEFAULT_WIFI_SSID);
  gWifiPass = prefs.getString("pass", DEFAULT_WIFI_PASS);
  gRotation = prefs.getUChar("rot", 0);
  gBrightness = prefs.getUChar("bl", 230);
  prefs.end();

  // Khởi tạo màn hình TFT
  tft.init();
  tft.setRotation(gRotation == 1 ? 1 : 0);
  tft.setSwapBytes(true); // Quan trọng để đúng màu RGB565 với TJpg_Decoder
  applyBacklight();

  TJpgDec.setJpgScale(1);
  TJpgDec.setCallback(tftOutput);

  // Cấp phát bộ đệm JPEG dùng chung trước khi khởi động Wi-Fi/BLE
  gJpegBuf = (uint8_t*)malloc(MAX_JPEG_SIZE);
  if (gJpegBuf != nullptr) {
    gJpegCap = MAX_JPEG_SIZE;
  } else {
    gJpegBuf = (uint8_t*)malloc(FALLBACK_JPEG_SIZE);
    gJpegCap = (gJpegBuf != nullptr) ? FALLBACK_JPEG_SIZE : 0;
  }
  Serial.printf("[MEM] JPEG buffer: %u bytes | Free heap: %u bytes\n", (unsigned)gJpegCap, ESP.getFreeHeap());

  if (gJpegCap == 0) {
    setRgbLed(true, false, false);
    tft.fillScreen(TFT_BLACK);
    tft.setTextColor(TFT_RED, TFT_BLACK);
    tft.drawString("Loi cap phat RAM JPEG!", 16, 100, 2);
  }

  drawStatusScreen();

  // Khởi chạy BLE để nhận cấu hình Wi-Fi Hotspot & gửi IP tự động cho APK
  startBleProvisioning();

  // Nếu đã có Wi-Fi Hotspot lưu từ trước thì kết nối ngay
  if (gWifiSsid.length() > 0) {
    connectToPhoneHotspot(gWifiSsid, gWifiPass, false);
  } else {
    updateStatusPayload("IDLE", "");
  }
}

void loop() {
  // Kiểm tra yêu cầu cấu hình Wi-Fi mới gửi từ BLE callback
  bool doConnect = false;
  bool doClear = false;
  String targetSsid;
  String targetPass;

  portENTER_CRITICAL(&gCfgMux);
  if (gPendingClearWifi) {
    doClear = true;
    gPendingClearWifi = false;
  }
  if (gPendingWifiConnect) {
    doConnect = true;
    gPendingWifiConnect = false;
    targetSsid = gWifiSsid;
    targetPass = gWifiPass;
  }
  portEXIT_CRITICAL(&gCfgMux);

  if (doClear) {
    clearWifiCredentials();
  }
  if (doConnect) {
    connectToPhoneHotspot(targetSsid, targetPass, true);
  }

  if (gPendingRestartBleAdv) {
    gPendingRestartBleAdv = false;
    delay(150);
    BLEDevice::startAdvertising();
  }

  tickBootButton();
  tickWifiState();
  flushBleStatusIfNeeded();

  if (WiFi.status() == WL_CONNECTED) {
    handleHttpClients();
  }

  // Nếu không còn nhận khung hình Live Map trong 15s thì hiện lại màn hình trạng thái IP
  if (gShowingLiveFrame && (millis() - gLastFrameAtMs > 15000UL)) {
    gShowingLiveFrame = false;
    gPendingRedrawStatus = true;
  }

  if (gPendingRedrawStatus && !gShowingLiveFrame) {
    gPendingRedrawStatus = false;
    gLastUiRefreshMs = millis();
    drawStatusScreen();
  } else if (!gShowingLiveFrame && (millis() - gLastUiRefreshMs > 5000UL)) {
    gLastUiRefreshMs = millis();
    drawStatusScreen();
  }

  delay(2);
}
