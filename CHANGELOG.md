# Changelog — EwwoNet TV

## [2.10.267] - 2026-12-28
- **Исправлен критический сбой «интернет ТВ пропадает за 1 нерабочей нодой»:** добавлен жёсткий порог **`MIN_VERIFIED_NODES_FOR_VPN = 3`** в `StatusFormatter`, `MainActivity`, `EwwoVpnService` и `PackageBootReceiver` (`ACTION_WAIT_AND_START`). Приложение **не вызывает `VpnService.Builder.establish()`**, пока в пуле нет минимум **3 реально проверенных (`E2EVerified`) рабочих узлов** — при поиске интернет ТВ остаётся свободным.
- **Постоянный автопоиск новых узлов и самозащита от мёртвого туннеля:** если проверенных узлов меньше 3 и сканирование не идёт, `MainActivity` и watchdog в `EwwoVpnService` (раз в 15 с, cooldown 25 с) автоматически запускают `CoreBridge.triggerScan()`. Если все узлы пропали при активном VPN (2 проверки подряд = 30 с), туннель автоматически останавливается, освобождая интернет ТВ.
- **Защита старых прошивок ТВ:** обёртка `runCatching` вокруг IPv6 TUN-маршрута и явная диагностика отказов `VpnService.protect(fd)`.
- **Встроенное OTA-автообновление (`TvUpdateController.kt`):** проверка **`androidTv`** на `https://ewwonet.ewwo.workers.dev/api/latest` (строго без телефонного `android` APK), allowlist HTTPS-URL, проверка размера, заголовка `PK\x03\x04` и `SHA-256`, сохранение `pending_tv_update.json`, баннер обновления и кнопка «Обновление» под пульт D-pad, `REQUEST_INSTALL_PACKAGES` + `FileProvider` (обновление `v2.10.266 → v2.10.267` ставится один раз вручную, далее обновления подтягиваются сами).
- Добавлены JUnit-тесты `TvReadinessGateTest` и `TvUpdateControllerTest`, обновлён `TvManifestAndLayoutTest`.

## [2.10.266] - 2026-12-28
- Первый отдельный релиз для Android TV (`com.ewwo.ewwonettv`, `versionCode 210266`) на базе проверенного универсального ядра `EwwoNet v2.10.266` (`ewwocore.aar`, `arm64-v8a` / `armeabi-v7a` / `x86_64`).
- Добавлена поддержка `LEANBACK_LAUNCHER`, растровый баннер `320×180` (`drawable-xhdpi/tv_banner.png`), `leanback`/`touchscreen required="false"`, принудительная горизонтальная ориентация `landscape`.
- Разработан 10-футовый ТВ-интерфейс `16:9` с безопасными полями overscan, контрастной подсветкой фокуса пульта (D-pad / OK / Back), кнопками включения защиты, обновления узлов, переключения `YouTube Desync`, журнала и окна «О программе» (`UpDate0909`, `https://t.me/UpDate0909`).
- Удалён телефонный `VpnTileService`, добавлена защита от `ActivityNotFoundException` при вызове `VpnService.prepare()` на урезанных ТВ-прошивках.
- Добавлены JUnit-тесты `StatusFormatterTest`, `PackageBootReceiverTest`, `TvManifestAndLayoutTest`.
