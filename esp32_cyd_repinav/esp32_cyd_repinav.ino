/*
 * ============================================================================
 *  RepiNav v2.0 — ESP32-2432S028 ("CYD" 2.8" ILI9341)
 *  Hỗ trợ đồng thời:
 *   1. Live Map / Driving View (Honda AB + 2 line xanh dương) qua POST /frame
 *   2. Native Simple HUD tốc độ tương phản cao (nền đen, vòng đỏ chữ trắng lớn)
 *      vẽ trực tiếp bằng TFT_eSPI (siêu nét, không mờ JPEG, nháy đỏ khi quá tốc độ)
 *      qua header X-Nav-* hoặc POST /hud
 *   3. Cấu hình Wi-Fi Hotspot điện thoại qua Bluetooth LE ("RepiNav-ESP32")
 *      và tự động trả IP về app RepiNav APK
 *
 *  API HTTP (cổng 8080):
 *   - GET  /ping                -> thông tin thiết bị, IP, mode, độ phân giải
 *   - POST /frame               -> nhận ảnh JPEG 240x320 hoặc 320x240 + header X-Nav-*
 *   - POST /hud                 -> cập nhật số liệu tốc độ/giới hạn/camera/tên đường
 *                                  để vẽ HUD gốc bằng TFT_eSPI
 *   - GET  /mode?set=map|hud    -> chuyển chế độ hiển thị Live Map <-> Native HUD
 *
 *  LỆNH BLUETOOTH (CHAR_CTRL):
 *   - ROT:0 / ROT:1             -> xoay Dọc (240x320) / Ngang (320x240)
 *   - MODE:MAP / MODE:HUD       -> đổi chế độ hiển thị
 *   - BL:30..255                -> chỉnh độ sáng màn hình
 *   - CLEAR_WIFI                -> xóa Wi-Fi đã lưu để ghép nối lại
 *   - PING                      -> phản hồi trạng thái IP
 *
 *  NÚT BOOT (GPIO 0):
 *   - Nhấn ngắn (< 0.8s)        -> xoay Dọc <-> Ngang
 *   - Nhấn vừa  (0.8s - 2.9s)   -> chuyển Live Frame <-> Native Simple HUD
 *   - Giữ lâu   (>= 3s)         -> xóa Wi-Fi đã lưu để cấu hình lại qua BLE
 *
 *  ĐÈN RGB TRẠNG THÁI (active-LOW trên bo CYD):
 *   - Xanh dương : Chờ cấu hình Wi-Fi qua Bluetooth
 *   - Vàng       : Đang kết nối tới Wi-Fi Hotspot điện thoại
 *   - Xanh lá    : Đã kết nối Wi-Fi / đang nhận dữ liệu RepiNav
 *   - Đỏ         : Lỗi cấp phát RAM hoặc cảnh báo quá tốc độ
 *
 *  CẤU HÌNH ARDUINO IDE / CI:
 *   - Board            : ESP32 Dev Module (esp32:esp32:esp32)
 *   - Partition Scheme : Huge APP (3MB No OTA / 1MB SPIFFS)
 *   - Thư viện         : TFT_eSPI (Bodmer), TJpg_Decoder (Bodmer)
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
#define DEFAULT_WIFI_SSID ""
#define DEFAULT_WIFI_PASS ""

static const uint16_t HTTP_PORT = 8080;
static const char* BLE_DEVICE_NAME = "RepiNav-ESP32";

// UUID đồng bộ với Esp32BleProvisioner.kt trong APK
#define SERVICE_UUID     "7b9a0001-3f2a-4c1b-9e8d-1a2b3c4d5e6f"
#define CHAR_WIFI_CFG    "7b9a0002-3f2a-4c1b-9e8d-1a2b3c4d5e6f"
#define CHAR_STATUS_IP   "7b9a0003-3f2a-4c1b-9e8d-1a2b3c4d5e6f"
#define CHAR_CTRL        "7b9a0004-3f2a-4c1b-9e8d-1a2b3c4d5e6f"

// Chân phần cứng ESP32-2432S028 (CYD)
static const int PIN_TFT_BL   = 21;
static const int PIN_LED_R    = 4;
static const int PIN_LED_G    = 16;
static const int PIN_LED_B    = 17;
static const int PIN_BTN_BOOT = 0;

// Bộ đệm JPEG dùng lại (tránh phân mảnh heap khi chạy song song Wi-Fi + BLE)
static const size_t MAX_JPEG_SIZE      = 44 * 1024;
static const size_t FALLBACK_JPEG_SIZE = 28 * 1024;

// Màu RGB565 cho Native Simple HUD
static const uint16_t COL_HUD_RED       = 0xD924; // #DC2626 đỏ đậm sắc nét
static const uint16_t COL_HUD_NEON_RED  = 0xF8A8; // #FF1744 đỏ neon cảnh báo
static const uint16_t COL_HUD_PINK_RING = 0xFEBA; // viền sáng khi quá tốc độ
static const uint16_t COL_HUD_DARK_BG   = 0x0000;
static const uint16_t COL_HUD_FLASH_BG  = 0x3801; // nền đỏ tối khi nháy quá tốc độ
static const uint16_t COL_HUD_MUTED     = 0x9517; // xám xanh
static const uint16_t COL_HUD_AMBER     = 0xFDE4; // vàng cam camera
static const uint16_t COL_HUD_BRAND     = 0x044A; // xanh ngọc RepiNav

enum DisplayMode : uint8_t {
  MODE_LIVE_FRAME = 0, // Hiển thị JPEG live từ điện thoại (Bản đồ / Xe AB + 2 line xanh)
  MODE_NATIVE_HUD = 1  // Tự vẽ Simple HUD gốc nền đen, vòng đỏ chữ trắng cực nét
};

struct NavTelemetry {
  int speedKmh = 0;
  int limitKmh = 0;
  int camDistMeters = -1;
  int nextDistMeters = 0;
  bool overSpeed = false;
  String clockText = "";
  String roadText = "";
  String maneuver = "";
};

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
volatile bool gPendingRedrawHud = false;
volatile bool gPendingStatusNotify = false;
volatile bool gPendingRestartBleAdv = false;

uint8_t gRotation = 0;       // 0 = dọc 240x320, 1 = ngang 320x240
uint8_t gBrightness = 235;   // 30..255
uint8_t gDisplayMode = MODE_LIVE_FRAME;

uint32_t gFramesReceived = 0;
uint32_t gLastFrameAtMs = 0;
bool gShowingLiveFrame = false;
bool gHudFlashPhase = false;
unsigned long gLastHudFlashMs = 0;

NavTelemetry gNav;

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
    if (gDisplayMode == MODE_NATIVE_HUD) {
      gPendingRedrawHud = true;
    } else {
      gPendingRedrawStatus = true;
    }
  }
}

void applyDisplayMode(uint8_t mode) {
  uint8_t target = (mode == MODE_NATIVE_HUD) ? MODE_NATIVE_HUD : MODE_LIVE_FRAME;
  if (gDisplayMode != target) {
    gDisplayMode = target;
    prefs.begin("repinav", false);
    prefs.putUChar("mode", gDisplayMode);
    prefs.end();
  }
  if (gDisplayMode == MODE_NATIVE_HUD) {
    gShowingLiveFrame = false;
    gPendingRedrawHud = true;
  } else {
    gPendingRedrawStatus = true;
  }
}

String urlDecodeSimple(const String& src) {
  String out;
  out.reserve(src.length());
  for (size_t i = 0; i < src.length(); i++) {
    char c = src[i];
    if (c == '+') {
      out += ' ';
    } else if (c == '%' && i + 2 < src.length()) {
      char h1 = src[i + 1];
      char h2 = src[i + 2];
      auto hexVal = [](char ch) -> int {
        if (ch >= '0' && ch <= '9') return ch - '0';
        if (ch >= 'a' && ch <= 'f') return ch - 'a' + 10;
        if (ch >= 'A' && ch <= 'F') return ch - 'A' + 10;
        return -1;
      };
      int v1 = hexVal(h1);
      int v2 = hexVal(h2);
      if (v1 >= 0 && v2 >= 0) {
        out += (char)((v1 << 4) | v2);
        i += 2;
      } else {
        out += c;
      }
    } else {
      out += c;
    }
  }
  return out;
}

// Chuyển chuỗi tiếng Việt đơn giản sang ASCII không dấu để font bitmap TFT_eSPI không bị lỗi ký tự
String toAsciiSafe(const String& s) {
  String out = s;
  out.replace("Đ", "D"); out.replace("đ", "d");
  out.replace("á", "a"); out.replace("à", "a"); out.replace("ả", "a"); out.replace("ã", "a"); out.replace("ạ", "a");
  out.replace("ă", "a"); out.replace("ắ", "a"); out.replace("ằ", "a"); out.replace("ẳ", "a"); out.replace("ẵ", "a"); out.replace("ặ", "a");
  out.replace("â", "a"); out.replace("ấ", "a"); out.replace("ầ", "a"); out.replace("ẩ", "a"); out.replace("ẫ", "a"); out.replace("ậ", "a");
  out.replace("é", "e"); out.replace("è", "e"); out.replace("ẻ", "e"); out.replace("ẽ", "e"); out.replace("ẹ", "e");
  out.replace("ê", "e"); out.replace("ế", "e"); out.replace("ề", "e"); out.replace("ể", "e"); out.replace("ễ", "e"); out.replace("ệ", "e");
  out.replace("í", "i"); out.replace("ì", "i"); out.replace("ỉ", "i"); out.replace("ĩ", "i"); out.replace("ị", "i");
  out.replace("ó", "o"); out.replace("ò", "o"); out.replace("ỏ", "o"); out.replace("õ", "o"); out.replace("ọ", "o");
  out.replace("ô", "o"); out.replace("ố", "o"); out.replace("ồ", "o"); out.replace("ổ", "o"); out.replace("ỗ", "o"); out.replace("ộ", "o");
  out.replace("ơ", "o"); out.replace("ớ", "o"); out.replace("ờ", "o"); out.replace("ở", "o"); out.replace("ỡ", "o"); out.replace("ợ", "o");
  out.replace("ú", "u"); out.replace("ù", "u"); out.replace("ủ", "u"); out.replace("ũ", "u"); out.replace("ụ", "u");
  out.replace("ư", "u"); out.replace("ứ", "u"); out.replace("ừ", "u"); out.replace("ử", "u"); out.replace("ữ", "u"); out.replace("ự", "u");
  out.replace("ý", "y"); out.replace("ỳ", "y"); out.replace("ỷ", "y"); out.replace("ỹ", "y"); out.replace("ỵ", "y");
  out.replace("Á", "A"); out.replace("À", "A"); out.replace("Ả", "A"); out.replace("Ã", "A"); out.replace("Ạ", "A");
  out.replace("Ă", "A"); out.replace("Ắ", "A"); out.replace("Ằ", "A"); out.replace("Ẳ", "A"); out.replace("Ẵ", "A"); out.replace("Ặ", "A");
  out.replace("Â", "A"); out.replace("Ấ", "A"); out.replace("Ầ", "A"); out.replace("Ẩ", "A"); out.replace("Ẫ", "A"); out.replace("Ậ", "A");
  out.replace("É", "E"); out.replace("È", "E"); out.replace("Ẻ", "E"); out.replace("Ẽ", "E"); out.replace("Ẹ", "E");
  out.replace("Ê", "E"); out.replace("Ế", "E"); out.replace("Ề", "E"); out.replace("Ể", "E"); out.replace("Ễ", "E"); out.replace("Ệ", "E");
  out.replace("Í", "I"); out.replace("Ì", "I"); out.replace("Ỉ", "I"); out.replace("Ĩ", "I"); out.replace("Ị", "I");
  out.replace("Ó", "O"); out.replace("Ò", "O"); out.replace("Ỏ", "O"); out.replace("Õ", "O"); out.replace("Ọ", "O");
  out.replace("Ô", "O"); out.replace("Ố", "O"); out.replace("Ồ", "O"); out.replace("Ổ", "O"); out.replace("Ỗ", "O"); out.replace("Ộ", "O");
  out.replace("Ơ", "O"); out.replace("Ớ", "O"); out.replace("Ờ", "O"); out.replace("Ở", "O"); out.replace("Ỡ", "O"); out.replace("Ợ", "O");
  out.replace("Ú", "U"); out.replace("Ù", "U"); out.replace("Ủ", "U"); out.replace("Ũ", "U"); out.replace("Ụ", "U");
  out.replace("Ư", "U"); out.replace("Ứ", "U"); out.replace("Ừ", "U"); out.replace("Ử", "U"); out.replace("Ữ", "U"); out.replace("Ự", "U");
  out.replace("Ý", "Y"); out.replace("Ỳ", "Y"); out.replace("Ỷ", "Y"); out.replace("Ỹ", "Y"); out.replace("Ỵ", "Y");
  return out;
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

bool tftOutput(int16_t x, int16_t y, uint16_t w, uint16_t h, uint16_t* bitmap) {
  if (y >= tft.height() || x >= tft.width()) return false;
  tft.pushImage(x, y, w, h, bitmap);
  return true;
}

// ------------------------- VẼ MÀN HÌNH NATIVE HUD --------------------------
void drawNativeSimpleHud() {
  const int W = tft.width();
  const int H = tft.height();
  const bool landscape = (W > H);
  const bool isOver = gNav.overSpeed || (gNav.limitKmh > 0 && gNav.speedKmh > gNav.limitKmh);
  const uint16_t bgCol = (isOver && gHudFlashPhase) ? COL_HUD_FLASH_BG : COL_HUD_DARK_BG;
  const uint16_t redCol = (isOver && gHudFlashPhase) ? COL_HUD_NEON_RED : COL_HUD_RED;

  tft.fillScreen(bgCol);

  if (isOver) {
    uint16_t borderCol = gHudFlashPhase ? COL_HUD_PINK_RING : COL_HUD_NEON_RED;
    for (int i = 0; i < 4; i++) {
      tft.drawRect(i, i, W - i * 2, H - i * 2, borderCol);
    }
  }

  String limitStr = (gNav.limitKmh > 0) ? String(gNav.limitKmh) : "--";
  String speedStr = String(max(0, gNav.speedKmh));
  String topLabel = isOver
      ? "QUA TOC DO!"
      : (gNav.clockText.length() > 0 ? gNav.clockText : "REPINAV HUD");
  String roadStr = toAsciiSafe(gNav.roadText);
  if (roadStr.length() == 0) roadStr = "Dang cho du lieu tu app...";

  if (!landscape) {
    // Dọc 240x320: Đồng hồ trên cùng -> Vòng đỏ lớn chữ trắng -> Tốc độ lớn -> Tên đường
    tft.setTextDatum(MC_DATUM);
    tft.setTextColor(isOver ? TFT_WHITE : COL_HUD_MUTED, bgCol);
    tft.drawString(topLabel, W / 2, 26, 4);

    // Vòng tròn đỏ đặc lớn + chữ trắng đậm tối đa
    const int cx = W / 2;
    const int cy = 112;
    const int radius = 60;
    tft.fillCircle(cx, cy, radius, redCol);
    tft.drawCircle(cx, cy, radius + 1, isOver ? COL_HUD_PINK_RING : TFT_WHITE);
    tft.drawCircle(cx, cy, radius + 2, isOver ? COL_HUD_PINK_RING : TFT_WHITE);

    tft.setTextColor(TFT_WHITE, redCol);
    if (limitStr.length() <= 2) {
      tft.drawString(limitStr, cx, cy + 2, 7); // Font 7 LED cỡ cực lớn
    } else {
      tft.drawString(limitStr, cx, cy + 2, 6);
    }

    // Tốc độ hiện tại cực lớn
    uint16_t speedCol = isOver ? (gHudFlashPhase ? TFT_WHITE : COL_HUD_NEON_RED) : TFT_WHITE;
    tft.setTextColor(speedCol, bgCol);
    tft.drawString(speedStr, W / 2, 218, 7);

    // Đơn vị + cảnh báo camera
    if (gNav.camDistMeters >= 0 && gNav.camDistMeters <= 1000) {
      tft.setTextColor(COL_HUD_AMBER, bgCol);
      String camLine = "km/h | CAM " + String(gNav.camDistMeters) + "m";
      tft.drawString(camLine, W / 2, 258, 2);
    } else {
      tft.setTextColor(isOver ? COL_HUD_PINK_RING : COL_HUD_MUTED, bgCol);
      tft.drawString("km/h", W / 2, 258, 2);
    }

    // Tên đường tối đa 2 dòng ngắn gọn ở đáy
    if (roadStr.length() > 26) roadStr = roadStr.substring(0, 25) + "..";
    tft.setTextColor(TFT_WHITE, bgCol);
    tft.drawString(roadStr, W / 2, 294, 2);
  } else {
    // Ngang 320x240: Vòng đỏ lớn trái, tốc độ lớn phải, tên đường ở dưới
    tft.setTextDatum(TL_DATUM);
    tft.setTextColor(isOver ? TFT_WHITE : COL_HUD_BRAND, bgCol);
    tft.drawString(topLabel, 14, 12, 4);

    if (gNav.camDistMeters >= 0 && gNav.camDistMeters <= 1000) {
      tft.setTextDatum(TR_DATUM);
      tft.setTextColor(COL_HUD_AMBER, bgCol);
      tft.drawString("CAM " + String(gNav.camDistMeters) + "m", W - 14, 16, 2);
    }

    const int cx = 86;
    const int cy = 118;
    const int radius = 60;
    tft.fillCircle(cx, cy, radius, redCol);
    tft.drawCircle(cx, cy, radius + 1, isOver ? COL_HUD_PINK_RING : TFT_WHITE);
    tft.drawCircle(cx, cy, radius + 2, isOver ? COL_HUD_PINK_RING : TFT_WHITE);

    tft.setTextDatum(MC_DATUM);
    tft.setTextColor(TFT_WHITE, redCol);
    tft.drawString(limitStr, cx, cy + 2, limitStr.length() <= 2 ? 7 : 6);

    const int sx = 232;
    uint16_t speedCol = isOver ? (gHudFlashPhase ? TFT_WHITE : COL_HUD_NEON_RED) : TFT_WHITE;
    tft.setTextColor(speedCol, bgCol);
    tft.drawString(speedStr, sx, 114, 7);
    tft.setTextColor(isOver ? COL_HUD_PINK_RING : COL_HUD_MUTED, bgCol);
    tft.drawString("km/h", sx, 154, 4);

    if (roadStr.length() > 36) roadStr = roadStr.substring(0, 35) + "..";
    tft.setTextColor(TFT_WHITE, bgCol);
    tft.drawString(roadStr, W / 2, 214, 2);
  }
}

void drawStatusScreen() {
  int W = tft.width();
  int H = tft.height();
  bool landscape = (W > H);

  tft.fillScreen(0x0843);
  tft.fillRect(0, 0, W, landscape ? 40 : 48, 0x0B2E);
  tft.fillRect(0, landscape ? 38 : 46, W, 3, 0x05BF);

  tft.setTextDatum(MC_DATUM);
  tft.setTextColor(TFT_WHITE, 0x0B2E);
  tft.drawString("RepiNav ESP32 v2", W / 2, landscape ? 20 : 24, 4);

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
    setRgbLed(false, true, false);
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
    tft.drawString("Cho Live Map / Xe AB / HUD...", W / 2, y + (landscape ? 35 : 42), 1);
  } else if (gWifiConnecting) {
    setRgbLed(true, true, false);
    tft.setTextColor(TFT_YELLOW, 0x0843);
    tft.drawString("Trang thai: Dang ket noi...", pad, y, 2);
  } else {
    setRgbLed(false, false, true);
    tft.setTextColor(TFT_ORANGE, 0x0843);
    tft.drawString("Mo app RepiNav > Thiet bi", pad, y, 2);
    y += 22;
    tft.setTextColor(TFT_SILVER, 0x0843);
    tft.drawString("Gui ten/mat khau Hotspot qua BLE", pad, y, 2);
  }

  tft.setTextDatum(BC_DATUM);
  tft.setTextColor(0x7BEF, 0x0843);
  String modeStr = (gDisplayMode == MODE_NATIVE_HUD) ? "HUD" : "MAP";
  String footer = modeStr + " | Heap:" + String(ESP.getFreeHeap() / 1024) + "K | F:" +
                  String(gFramesReceived) + " | " + (gRotation == 1 ? "320x240" : "240x320");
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
    String ssid = (nl >= 0) ? raw.substring(0, nl) : raw;
    String pass = (nl >= 0) ? raw.substring(nl + 1) : "";
    ssid.trim();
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
    } else if (cmd == "MODE:MAP") {
      applyDisplayMode(MODE_LIVE_FRAME);
    } else if (cmd == "MODE:HUD") {
      applyDisplayMode(MODE_NATIVE_HUD);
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
}

void connectToPhoneHotspot(const String& ssid, const String& pass, bool saveToNvs) {
  if (ssid.length() == 0) return;
  if (saveToNvs) saveWifiCredentials(ssid, pass);

  Serial.printf("[WiFi] Ket noi hotspot: %s\n", ssid.c_str());
  WiFi.mode(WIFI_STA);
  WiFi.setSleep(false);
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
      if (gDisplayMode == MODE_NATIVE_HUD) {
        gPendingRedrawHud = true;
      } else if (!gShowingLiveFrame) {
        gPendingRedrawStatus = true;
      }
    }
  } else {
    if (gWifiWasConnected) {
      gWifiWasConnected = false;
      gShowingLiveFrame = false;
      gLastReconnectAttemptMs = millis();
      updateStatusPayload("FAILED", gWifiSsid);
      gPendingRedrawStatus = true;
    } else if (gWifiConnecting && (millis() - gWifiConnectStartedMs > 18000UL)) {
      gWifiConnecting = false;
      gLastReconnectAttemptMs = millis();
      updateStatusPayload("FAILED", gWifiSsid);
      gPendingRedrawStatus = true;
    } else if (!gWifiConnecting && gWifiSsid.length() > 0 && (millis() - gLastReconnectAttemptMs > 12000UL)) {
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

void applyNavHeader(const String& keyLower, const String& rawVal) {
  if (keyLower == "x-nav-speed") {
    gNav.speedKmh = rawVal.toInt();
  } else if (keyLower == "x-nav-limit") {
    gNav.limitKmh = rawVal.toInt();
  } else if (keyLower == "x-nav-cam") {
    gNav.camDistMeters = rawVal.toInt();
  } else if (keyLower == "x-nav-dist") {
    gNav.nextDistMeters = rawVal.toInt();
  } else if (keyLower == "x-nav-maneuver") {
    gNav.maneuver = rawVal;
  } else if (keyLower == "x-nav-instruction" || keyLower == "x-nav-road") {
    gNav.roadText = urlDecodeSimple(rawVal);
  } else if (keyLower == "x-nav-clock") {
    gNav.clockText = urlDecodeSimple(rawVal);
  } else if (keyLower == "x-nav-over") {
    gNav.overSpeed = (rawVal == "1" || rawVal == "true");
  }
}

void parseHudBody(const String& body) {
  int start = 0;
  while (start < (int)body.length()) {
    int amp = body.indexOf('&', start);
    if (amp < 0) amp = body.length();
    String pair = body.substring(start, amp);
    int eq = pair.indexOf('=');
    if (eq > 0) {
      String k = pair.substring(0, eq);
      String v = urlDecodeSimple(pair.substring(eq + 1));
      k.trim();
      k.toLowerCase();
      if (k == "speed") gNav.speedKmh = v.toInt();
      else if (k == "limit") gNav.limitKmh = v.toInt();
      else if (k == "cam") gNav.camDistMeters = v.toInt();
      else if (k == "road") gNav.roadText = v;
      else if (k == "clock") gNav.clockText = v;
      else if (k == "over") gNav.overSpeed = (v == "1" || v == "true");
    }
    start = amp + 1;
  }
}

void handleHttpClients() {
  WiFiClient client = httpServer.available();
  if (!client) return;

  client.setNoDelay(true);
  client.setTimeout(2500);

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

  while (client.connected()) {
    String h = client.readStringUntil('\n');
    h.trim();
    if (h.length() == 0) break;

    int colon = h.indexOf(':');
    if (colon <= 0) continue;
    String keyLower = h.substring(0, colon);
    keyLower.trim();
    keyLower.toLowerCase();
    String val = h.substring(colon + 1);
    val.trim();

    if (keyLower == "content-length") {
      contentLength = (size_t)val.toInt();
    } else if (keyLower == "transfer-encoding" && val.indexOf("chunked") >= 0) {
      isChunked = true;
    } else if (keyLower.startsWith("x-nav-")) {
      applyNavHeader(keyLower, val);
    }
  }

  if (method == "GET" && path.startsWith("/ping")) {
    String info = "RepiNav-CYD-v2 " + WiFi.localIP().toString() + " " +
                  String(tft.width()) + "x" + String(tft.height()) +
                  " mode=" + String(gDisplayMode == MODE_NATIVE_HUD ? "hud" : "map");
    sendHttpResponse(client, 200, "OK", info);
    client.stop();
    return;
  }

  if (method == "GET" && path.startsWith("/mode")) {
    if (path.indexOf("set=hud") >= 0) {
      applyDisplayMode(MODE_NATIVE_HUD);
    } else if (path.indexOf("set=map") >= 0) {
      applyDisplayMode(MODE_LIVE_FRAME);
    }
    sendHttpResponse(client, 200, "OK", gDisplayMode == MODE_NATIVE_HUD ? "hud" : "map");
    client.stop();
    return;
  }

  if (method == "POST" && path.startsWith("/hud")) {
    if (contentLength > 0 && contentLength < 1024) {
      String body;
      body.reserve(contentLength + 1);
      unsigned long dl = millis() + 800;
      while (body.length() < contentLength && millis() < dl) {
        if (client.available()) {
          body += (char)client.read();
        } else if (!client.connected()) {
          break;
        } else {
          delay(1);
        }
      }
      parseHudBody(body);
    }
    gDisplayMode = MODE_NATIVE_HUD;
    gShowingLiveFrame = false;
    gLastFrameAtMs = millis();
    gNav.overSpeed = (gNav.limitKmh > 0 && gNav.speedKmh > gNav.limitKmh);
    setRgbLed(gNav.overSpeed, !gNav.overSpeed, false);
    drawNativeSimpleHud();
    sendHttpResponse(client, 200, "OK", "HUD_OK");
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
        received += readExactBytes(client, gJpegBuf + received, chunkLen, 2000);
        client.readStringUntil('\n');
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

    // Nếu người dùng đang bật cưỡng chế Native HUD bằng nút BOOT, chỉ cập nhật số liệu
    if (gDisplayMode == MODE_NATIVE_HUD) {
      gNav.overSpeed = (gNav.limitKmh > 0 && gNav.speedKmh > gNav.limitKmh);
      gLastFrameAtMs = millis();
      gFramesReceived++;
      setRgbLed(gNav.overSpeed, !gNav.overSpeed, false);
      drawNativeSimpleHud();
      sendHttpResponse(client, 200, "OK", "HUD_SYNC");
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
      bool over = (gNav.limitKmh > 0 && gNav.speedKmh > gNav.limitKmh);
      setRgbLed(over, !over, false);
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
    } else if (heldMs >= 800UL) {
      // Nhấn giữ ~1 giây: chuyển Live Frame (Map/Xe AB) <-> Native Simple HUD
      applyDisplayMode(gDisplayMode == MODE_LIVE_FRAME ? MODE_NATIVE_HUD : MODE_LIVE_FRAME);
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

  prefs.begin("repinav", true);
  gWifiSsid = prefs.getString("ssid", DEFAULT_WIFI_SSID);
  gWifiPass = prefs.getString("pass", DEFAULT_WIFI_PASS);
  gRotation = prefs.getUChar("rot", 0);
  gBrightness = prefs.getUChar("bl", 235);
  gDisplayMode = prefs.getUChar("mode", MODE_LIVE_FRAME);
  prefs.end();

  tft.init();
  tft.setRotation(gRotation == 1 ? 1 : 0);
  tft.setSwapBytes(true);
  applyBacklight();

  TJpgDec.setJpgScale(1);
  TJpgDec.setCallback(tftOutput);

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

  if (gDisplayMode == MODE_NATIVE_HUD) {
    drawNativeSimpleHud();
  } else {
    drawStatusScreen();
  }

  startBleProvisioning();

  if (gWifiSsid.length() > 0) {
    connectToPhoneHotspot(gWifiSsid, gWifiPass, false);
  } else {
    updateStatusPayload("IDLE", "");
  }
}

void loop() {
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

  if (doClear) clearWifiCredentials();
  if (doConnect) connectToPhoneHotspot(targetSsid, targetPass, true);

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

  // Nháy viền đỏ ở Native HUD khi quá tốc độ
  if (gDisplayMode == MODE_NATIVE_HUD && (gNav.overSpeed || (gNav.limitKmh > 0 && gNav.speedKmh > gNav.limitKmh))) {
    if (millis() - gLastHudFlashMs > 380UL) {
      gLastHudFlashMs = millis();
      gHudFlashPhase = !gHudFlashPhase;
      gPendingRedrawHud = true;
    }
  } else {
    gHudFlashPhase = false;
  }

  if (gPendingRedrawHud && gDisplayMode == MODE_NATIVE_HUD) {
    gPendingRedrawHud = false;
    drawNativeSimpleHud();
  }

  if (gDisplayMode == MODE_LIVE_FRAME) {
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
  }

  delay(2);
}
