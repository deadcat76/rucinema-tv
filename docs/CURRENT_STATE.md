# Передача проекта

Снимок после выпуска **v1.2.1** и завершения этапов `#5` (D-Pad автотесты) и `#6` (разделение `MainViewModel`). Перед работой проверь `git status -sb`, `git log -3 --oneline`, `gh release list` и открытые PR. При расхождении используй живую историю Git и статус GitHub.

| База | Состояние на момент передачи |
|---|---|
| v1.2.1 · код 5 | Опубликована (`Latest`), тег `v1.2.1` → `7c6d401`. Включает PR № 1, PR № 8 (изоляция ошибок `libtorrent`, #3) и PR № 9 (динамический диапазон годов и тесты, #4). SHA-256 APK: `49c60a107e25b0274945b2f47dc1f75138d10ecc57c7ad4dc71b6e307e1c646b`. |
| Развитие после 1.2.1 (`main`) | Влиты PR № 10 (docs), PR № 11 (повторяемые D-Pad тесты `DpadNavigationTest`, #5), PR № 12 (`PlaybackController`, #6 этап 1), PR № 13 (`CatalogController`, #6 этап 2); завершающий PR ветки `refactor/antigravity-issue-6-account-settings` выделяет `AccountSettingsController` и закрывает #6. Версия в `app/build.gradle.kts` остаётся `1.2.1` (код 5) до задачи на выпуск следующей версии. |
| v1.2.0 · код 4 | Предыдущий релиз, `e234b21`. Контрольная база для проверки обновления без потери данных. |
| Инфраструктура | GitHub Actions (`Android`) зелёный на `main` и теге `v1.2.1`. Локальная публикация `v1.2.1` выполнена через `scripts/release.ps1 -Publish -Version 1.2.1` с тем же сертификатом подписи. |

## Что проверено

- JVM-тесты (`testDebugUnitTest`): **53/53 пройдено** (включая `TorrentSessionErrorTrackerTest`, `CollectionCuratorTest`, `PlaybackControllerTest`, `CatalogControllerTest`, `AccountSettingsControllerTest`).
- D-Pad автотесты (`connectedDebugAndroidTest` / `DpadNavigationTest` на AVD `MiBoxS_TV`, API 34): **3/3 пройдено** без мыши (подтверждены в PR № 11, № 12, № 13).
- `lintDebug` и `lintVitalRelease` — 0 ошибок; `assembleDebug`, `assembleRelease` и `assembleDebugAndroidTest` успешно собраны.
- На `MiBoxS_TV` установлен и запущен релизный `RuCinema-TV-1.2.1.apk` (холодный старт `MainActivity` — 1176 мс, снимок эмулятора сохранён).
- Живая проверка на физической Xiaomi TV Box S (обновление поверх `1.2.0`, замеры старта HD/4K, быстрая смена серии и ротация кэша) остаётся открытой в [№ 2](https://github.com/deadcat76/rucinema-tv/issues/2) и [№ 3](https://github.com/deadcat76/rucinema-tv/issues/3).

## Продолжить

1. Выполнить живую проверку `RuCinema-TV-1.2.1.apk` на Xiaomi TV Box S по [№ 2](https://github.com/deadcat76/rucinema-tv/issues/2) и закрыть живую часть [№ 3](https://github.com/deadcat76/rucinema-tv/issues/3).
2. Перейти к [№ 7](https://github.com/deadcat76/rucinema-tv/issues/7) (улучшение выбора серий с пульта — отображение прогресса, текущая серия, восстановление позиции на длинном сезоне) в отдельной ветке от `origin/main`, с проверкой через `DpadNavigationTest` и новыми тестами.
3. Примечание для AVD: `connectedDebugAndroidTest` удаляет `com.dlna.rucinema` после прогона — для сохранения настроек и истории на `MiBoxS_TV` запускайте инструментальные тесты на отдельном тестовом AVD.
4. Для параллельных задач вести оперативный статус в GitHub Issues и описании PR, не редактируя этот файл одновременно из двух сред.
