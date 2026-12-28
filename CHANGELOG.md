# Changelog — EwwoNet TV

## [2.10.275] - 2026-12-28
- **Устранена потеря сети сразу после установки обновления (`versionCode 210275`):**
  - Перед запуском системного установщика `PackageInstaller` (`Обновление` / `Установить`) `MainActivity.installPendingUpdate()` теперь сначала штатно отключает активный `tun0` (`EwwoVpnService.stop()` + `stopVpnBlocking(5000L)`), чтобы Android не убивал работающий VPN-процесс посреди обновления.
  - В `PackageBootReceiver.kt` отключён автозапуск VPN в фоне по событию `MY_PACKAGE_REPLACED`, чтобы после обновления ТВ оставался на нативном интернете до ручного нажатия «Запустить».
- **Устранено бесконечное зависание на оранжевой кнопке «Идёт настройка» (10+ минут):**
  - В `MainActivity.kt` добавлен жёсткий таймаут подготовки `PREPARE_TIMEOUT_MS = 90 000 мс` с честным возвратом в «Запустить» и понятным диалогом (без счётчиков `X/3`).
  - Добавлен флаг `EXTRA_STOPPED` в `ACTION_VPN_STATE` и синхронизация с `EwwoVpnService.isServiceRunningOrWaiting` / `lastStopError`, чтобы UI никогда не зависал в «Идёт настройка» после тихой остановки службы или пропущенного broadcast.
  - Исправлен `EwwoVpnService.kt`: убран тихий пропуск команды запуска при `transitionBusy == true` (теперь broadcast отправляется корректно), уменьшен `WAIT_FOR_NODES_TIMEOUT_MS` до `90 с`, `startForeground` защищён `runCatching`.
  - Улучшена строка состояния (`StatusFormatter.formatWarmupMessage`): честно показывает, идёт ли поиск, не найдены ли маршруты или проверяются резервы.
- **Проверена и исправлена каждая кнопка интерфейса:**
  - `YouTube Desync`: исправлен **критический баг потока** (`lifecycleScope.launch(Dispatchers.IO)` вызывал `refreshStatusSuspended()` и обновлял `View` с фонового потока → `CalledFromWrongThreadException`); теперь обновление UI идёт строго на `Dispatchers.Main`, а `CoreBridge.toggleSetting` безопасно дожидается инициализации ядра.
  - `Обновить узлы`: добавлена проверка инициализации ядра и честное сообщение по флагу `"started"` (запущен поиск или уже идёт).
  - `Обновление` / `Установить` / `Позже`: остановка активного VPN перед установкой + диалог ошибки при сбое установщика.
  - `О программе`: прямой переход на сайт в новом окне, а при отсутствии браузера на ТВ — читаемый диалог с `UpDate0909`, `@UpDate0909`, сайтом и донатом.
- Добавлен unit-тест `TvUiStateAndButtonsTest`, обновлён `PackageBootReceiverTest`.

## [2.10.274] - 2026-12-28
- **Устранено зависание `tun0` после нажатия «Отключить ускорение» (интернет на ТВ восстанавливается сразу без перезагрузки из розетки, `versionCode 210274`):**
  - В Go-ядре (`ewwocore.aar`, `internal/tun/netstack.go`): `Netstack.Close()` теперь ограничен таймаутом `1500ms` (вместо бесконечного ожидания зависших DNS/TCP/UDP соединений до `6–75s`).
  - В Go-ядре (`internal/tun/manager_other.go`): добавлен мгновенный `Manager.CloseFDNow()`, закрывающий `/dev/tun` под `m.mu` без ожидания `m.opMu` и дренирования `Netstack`, с `sync.Once` и явным логированием закрытия FD; ожидание `m.wg.Wait()` ограничено `1000ms`.
  - В Go-ядре (`pkg/mobilecore/core.go`, `start_vpn_other.go`): добавлен счётчик поколений `stopGen` — `StopVPN()` закрывает `tunFD` до захвата `vpnMu`, а параллельный `StartVPNWithFD` не может заново открыть `tun0` после команды остановки и гарантированно закрывает `tunFD` при любой ошибке до `StartWithFD`.
  - В `CoreBridge.kt`: `stopVpnBlocking(5000L)` (и `stopVpn`/`stopVpnAsync`) теперь вызывает `Mobilecore.stopVPN()` на отдельном daemon-потоке (`ewwonet-stop-vpn`), не вставая в очередь за `lifecycleExec` и не пропуская вызов при `!initialized`; добавлена проверка `VpnStartPreHandoffException` для исключения двойного закрытия FD.
  - В `EwwoVpnService.kt`: `ACTION_STOP` перенесён на выделенный `stopWorker` (не ждёт завершения `waitForNodesAndStart()` на `worker`), прерывает `workerThread`, закрывает незакреплённый `activePfd`; `onDestroy()` всегда вызывает `stopVpnBlocking()` без проверки `isVpnRunning()` (которая успевала стать `false` до завершения `tunMgr.Stop()`).
  - В `MainActivity.kt`: кнопка «Отключить ускорение» срабатывает по `isVpnRunning() || lastVpnOn || lastStatusState?.tunRunning == true`.
  - Расширены unit-тесты `TvStopTeardownTest` и добавлены Go-тесты `netstack_close_test.go` / `manager_other_test.go`.

## [2.10.273] - 2026-12-28
- **Прямой доступ (без прокси) для «24ТВ» и российских ТВ-приложений (`versionCode 210273`):**
  - В Go-ядро (`internal/dns/pac_rules.go`) добавлены домены `24h.tv` (включая все CDN `*.24h.tv`), `smotreshka.tv`, `peers.tv`, `limehd.tv`, `premier.one`, `more.tv` в `russianExactOrSuffix` (`laneDirect`).
  - В `EwwoVpnService.kt` добавлен прямой обход `tun0` (`addDisallowedApplication`) для установленных российских ТВ-приложений: `ag.tv.a24h` (**24ТВ**), `ru.ivi.client`, `tv.okko.androidtv`, `ru.more.play`, `ru.rt.video.app.tv`, `ru.rutube.app`, `ru.kinopoisk`, `ru.kinopoisk.tv`, `gpm.tnt_premier`, `ru.mts.mtstv`, `com.vk.tv`, `ru.cn.tv`, `ru.vgtrk.smotrim.tv`. (`SmartTube` и `YouTube TV` остаются ускоряемыми!)
- **Исправлено OTA-обновление на ТВ (прямой путь + GitHub API + локальный прокси EwwoNet):**
  - В `TvUpdateController.kt` добавлен резервный источник `https://api.github.com/repos/UpDate0909/EwwoNetTV/releases/latest` (с проверкой allowlist, размера, `PK\x03\x04` и `SHA-256`) и автоматический переход через локальный прокси ядра (`CoreBridge.getProxyAddr()` → `Mobilecore.proxyAddr()`), если российский провайдер блокирует `workers.dev` или GitHub.
  - В `MainActivity.kt` при неудачной фоновой проверке повтор идёт через `2 минуты` (вместо `30`), а также автоматически запускается при подключении VPN; при ручном нажатии «Обновление» после загрузки сразу открывается окно установки, а при ошибке показывается читаемый диалог `AlertDialog` вместо исчезающего тоста.
- Обновлены unit-тесты `TvUpdateControllerTest` и `TvStopTeardownTest`.

## [2.10.272] - 2026-12-28
- **Чистое отключение туннеля и мгновенный возврат интернета по кабелю Ethernet на Салют ТВ (`1.103.91-b32274`, `versionCode 210272`):**
  - В `CoreBridge.kt` добавлен ограниченный по времени синхронный `stopVpnBlocking(timeoutMs = 2500L)`.
  - В `EwwoVpnService.kt` `onDestroy()`, `onRevoke()` и `stopVpnAndSelfInternal()` теперь закрывают `tun0` синхронно (вместо асинхронного `stopVpnAsync()`), а `onStartCommand` возвращает `START_NOT_STICKY` вместо `START_STICKY` (чтобы прошивка ТВ не переподнимала пустой VPN после ручного выключения).
  - Виртуальный IPv6-маршрут `fdfe:ed10:9090::2` / `::/0` теперь добавляется только если на активном интерфейсе ТВ реально есть глобальный IPv6-адрес (`shouldEnableIpv6Trap`) — на IPv4-only Ethernet (как на Салют ТВ) удаление лишнего `::/0` больше не тормозит восстановление сети.
  - Добавлен unit-тест `TvStopTeardownTest`.

## [2.10.271] - 2026-12-28
- **Экстренная стабилизация для Салют ТВ (Сбер `1.103.91-b32274`) и Android (`versionCode 210271`):**
  - Убраны фоновая проба `TriggerAndroidYouTubeProbe` при старте VPN и вызовы `RecordDialFailure` / `RotateNode` против глобального пула прокси, которые в `v2.10.270` вызывали постоянную ротацию узлов и обрывы интернета у всех приложений ТВ.
  - Сохранены: исправленная кнопка `YouTube Desync` (`"youtube"` без ошибки `400`), пассивный неразрушающий 30-минутный откат `androidYouTubeOverseasUntil` (включается строго при реальном сбое YouTube desync без трогания пула прокси), сохранение узлов при обновлении и кнопка «О программе» → сайт.
- **Улучшена устойчивость OTA-обновления на прошивках ТВ (`TvUpdateController.kt`):** добавлены `User-Agent: EwwoNetTV/<ver>`, повтор запроса и увеличенные таймауты, точные префиксы этапов ошибок (`[API]` / `[DL]` / `[SHA]` / `[INSTALL_PERM]`) и fallback-переходы к настройкам приложения/безопасности, если на Салют ТВ отсутствует экран `ACTION_MANAGE_UNKNOWN_APP_SOURCES`.

## [2.10.270] - 2026-12-28
- **Исправлена кнопка `YouTube Desync` (`versionCode 210270`):** в `MainActivity.kt` исправлено имя сервиса `"youtube_desync"` → `"youtube"` (устранена ошибка `400 unknown service "youtube_desync"` с экрана ТВ). Добавлена проверка в `TvManifestAndLayoutTest`.
- **Автоисправление YouTube без `WinDivert` (пересобран `ewwocore.aar`):**
  - В Go-ядро добавлена фоновая проверка `TriggerAndroidYouTubeProbe` (`GET https://www.youtube.com/generate_204` через прямой сокетный desync). При сбое ядро автоматически переводит **все** YouTube-хосты (`youtube.com`, `youtubei.googleapis.com`, `googlevideo.com`, `ytimg.com`, `ggpht.com`) на проверенный зарубежный прокси-туннель на `30 минут` (без 6-секундных зависаний и ежеминутного отката), проверяя реальный ответ YouTube через выбранный узел.
  - Переключение на 30 минут также активируется после первого реального сбоя desync на любом YouTube-хосте; ручное «Обновить узлы» сбрасывает кэш и перепроверяет сеть заново.
- `scripts/build_tv_apk.ps1`: автоматический выбор кэшированного Gradle `8.12`.

## [2.10.269] - 2026-12-28
- **Сохранение найденных рабочих узлов при обновлении (`versionCode 210269`):** в `AssetBootstrap.kt` убрана перезапись `verified_overseas_pool.json`, `working_sources.json`, `working_dns_pool.json`, `working_desync_strategies.json` и `knowledge_base.json` при смене версии приложения — файлы засеваются из APK только если отсутствуют или повреждены (`< 3` байт). При запуске Go-ядро (`preloadVerifiedPool` + Stage 1A) сначала перепроверяет сохранённые узлы и только потом ищет новые.
- **Кнопка «О программе» → прямой переход на сайт:** по нажатию на «О программе» сразу открывается `https://ewwonet.ewwo.workers.dev/` в новом окне (`FLAG_ACTIVITY_NEW_TASK`), с безопасным `Toast` при отсутствии браузера на ТВ.
- Добавлен unit-тест `AssetBootstrapTest`.

## [2.10.268] - 2026-12-28
- **Исправлен deadlock запуска (на фото: найдено `19/3` узлов, но VPN не включался):** в Go-ядре флаг `ready_browser` всегда равен `false`, пока `MasterEnabled = false` (VPN выключен). Убрана проверка `st.readyBrowser` из `StatusFormatter.canStartVpn` и `shouldAutoRescan` — теперь используется реальный счётчик проверенных рабочих узлов `browserNodesCount >= 3`, поэтому ускорение запускается сразу после готовности пула.
- **Очищен интерфейс ТВ по отзывам с реального экрана:**
  - Убраны внутренние счётчики `X/3` из всех текстов и уведомлений (порог 3 узлов остаётся строго под капотом).
  - Убраны кнопка «Журнал работы», верхние плашки «Узлы / ИИ / YouTube», строка «Разработчик» из футера (информация об `UpDate0909` и кликабельные ссылки `t.me/UpDate0909`, сайт и донат находятся в окне «О программе»).
  - Увеличены безопасные поля под overscan телевизора (`44dp` по бокам, `32dp` снизу), чтобы нижняя строка подсказки пульта не обрезалась.
- **Новые 3 состояния главной кнопки (без авто-запуска VPN при открытии приложения):**
  1. `Запустить` (синяя, стиль Windows) — ожидание нажатия; ядро тихо прогревается в фоне.
  2. `Идёт настройка` (оранжевая) — после нажатия проверяет готовность пула и поднимает туннель.
  3. `Отключить ускорение` (зелёная) — туннель активно работает.
- Обновлены unit-тесты `TvReadinessGateTest` (регрессия на снимок `19` узлов с `readyBrowser=false`), `StatusFormatterTest` и `TvManifestAndLayoutTest`.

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
