# Changelog — EwwoNet TV

## [2.10.266] - 2026-12-28
- Первый отдельный релиз для Android TV (`com.ewwo.ewwonettv`, `versionCode 210266`) на базе проверенного универсального ядра `EwwoNet v2.10.266` (`ewwocore.aar`, `arm64-v8a` / `armeabi-v7a` / `x86_64`).
- Добавлена поддержка `LEANBACK_LAUNCHER`, растровый баннер `320×180` (`drawable-xhdpi/tv_banner.png`), `leanback`/`touchscreen required="false"`, принудительная горизонтальная ориентация `landscape`.
- Разработан 10-футовый ТВ-интерфейс `16:9` с безопасными полями overscan, контрастной подсветкой фокуса пульта (D-pad / OK / Back), кнопками включения защиты, обновления узлов, переключения `YouTube Desync`, журнала и окна «О программе» (`UpDate0909`, `https://t.me/UpDate0909`).
- Удалён телефонный `VpnTileService`, добавлена защита от `ActivityNotFoundException` при вызове `VpnService.prepare()` на урезанных ТВ-прошивках.
- Добавлены JUnit-тесты `StatusFormatterTest`, `PackageBootReceiverTest`, `TvManifestAndLayoutTest`.
