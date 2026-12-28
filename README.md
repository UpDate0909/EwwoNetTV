# EwwoNet TV для Android TV (`v2.10.270`)

Клиент **EwwoNet TV** (`com.ewwo.ewwonettv`) для телевизоров и приставок Android TV / Google TV / Fire TV на базе универсального Go-ядра [`EwwoNet v2.10.266`](../EwwoNet) (`ewwocore.aar`, ABI `arm64-v8a`, `armeabi-v7a`, `x86_64`).

- **Разработчик / издатель:** `UpDate0909` — Telegram: [@UpDate0909](https://t.me/UpDate0909)  
- **Официальный сайт:** https://ewwonet.ewwo.workers.dev/  
- **Поддержать проект:** https://ewwonet.ewwo.workers.dev/donate/  
- **Другие платформы:** [Windows](https://github.com/UpDate0909/EwwoNetWindows) · [Android](https://github.com/UpDate0909/EwwoNetAndroid) · [iOS (каркас)](../EwwoNetIOS)

## Особенности Android TV
- Поддержка Leanback (`LEANBACK_LAUNCHER`), баннер `320×180`, `android.software.leanback` и `android.hardware.touchscreen` с `required="false"`.
- Горизонтальный интерфейс `16:9` с отступами под overscan и заметной подсветкой фокуса (`D-pad` / `OK` / `Back`).
- Отсутствие телефонного Quick Settings Tile и безопасная обработка отсутствующего системного диалога VPN на урезанных ТВ-прошивках.
- Автоматическое удержание YouTube на прямом `Desync` до реального cooldown и мягкий приоритет `DE, CZ, LV, LT, EE, IL, AM, GE, KZ` при откате (чёрный список `RU, BY, CN, IR, KP`, без белых списков).

## Сборка и установка по ADB
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\build_tv_apk.ps1
adb connect <TV_IP>:5555
adb install -r .\dist\EwwoNetTV_v2.10.270.apk
```
