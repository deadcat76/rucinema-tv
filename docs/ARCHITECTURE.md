# Архитектура

Один модуль `:app`. Исходники в `app/src/main/java/com/dlna/rucinema`, JVM-тесты в `app/src/test/java/com/dlna/rucinema`, D-Pad тесты в `app/src/androidTest/java/com/dlna/rucinema`. Kotlin, Compose TV, корутины.

| Задача | Где искать |
|---|---|
| Вход и UI | MainActivity, RuCinemaApp, ui/MainViewModel (координатор состояния). Бизнес-логика разделена на ui/CatalogController, ui/PlaybackController и ui/AccountSettingsController. |
| Каталог | ui/CatalogController, data/CollectionCurator, ui/screens/HomeScreen, CatalogFilter, DetailsAndEpisodesOverlay, ui/components/CatalogFocus и TvComponents отвечают за загрузку подборок, поиск, ряды, фильтры, карточки и фокус. |
| Данные | data/RuTrackerRepository получает HTML через network/NetworkManager. data/parser/RuTrackerHtmlParser и ReleaseTitleParser преобразуют его в data/model/Models. CatalogIndex поддерживает гостевую выборку. |
| Настройки и история | ui/AccountSettingsController, data/SettingsRepository и PlaybackHistory. Ключ продолжения учитывает тему и индекс файла. Сохраняй совместимость существующих записей. |
| Поток | torrent/TorrentStreamCoordinator, BuiltInTorrentEngine (libtorrent4j), TorrentSessionErrorTracker или TorrServerClient. OpeningPlan вычисляет стартовые части, PieceBudget и StreamCache ограничивают хранение. |
| Чтение видео | LocalTorrentHttpServer обслуживает HTTP Range. Переход на позицию требует доступных частей возле точки чтения. TorrentStreamService поддерживает фоновую работу. |
| Плеер | player/CinemaPlayerScreen использует Media3 и FFmpeg. ui/PlaybackController, ExternalPlayerLauncher и ui/ExternalLaunchGate отвечают за запуск, передачу во внешний плеер и сохранение прогресса. |
| Пульт | ui/screens/PhoneRemotePanel, remote/PhoneRemoteSession, RemoteConfigWebServer, RemoteAccess. При закрытии панели проверяй недействительность старой ссылки. |

## Особенности 1.2.1

При активной сессии подборки запрашивают tracker.php, при отсутствии результатов — страницы разделов. Для новинок сначала запрашиваются два года, при нехватке — третий. Дедупликация по названию применяется при восьми и более уникальных названиях.

Встроенный движок задаёт приоритет стартовых частей и хвоста. После готовности начала открывает окно чтения. Индикатор загрузки стартовых частей и запас Media3 в секундах отражают разные этапы. Для диагностики фиксируй отдельно время получения метаданных, готовности частей и первого кадра.

## Защита от устаревших операций в 1.2.2

Контроллеры UI работают в viewModelScope. При замене запроса проверяй активность перед записью результата, включая ветки ошибок. SettingsRepository сверяет ревизию аккаунта перед записью профиля из каталога или явного обновления. В TorrServer результат сверяется с активной Job под блокировкой запуска. Для libtorrent один InfoHash может пережить несколько смен серий. Владелец потока определяется по уникальной папке stream_* при поиске handle для удаления или повторной активации.
