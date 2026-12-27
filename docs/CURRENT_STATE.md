# Передача проекта

Снимок после публикации **v1.2.1**. Перед работой проверь `git status -sb`, `git log -3 --oneline`, `gh release list` и открытые PR. При расхождении используй живую историю Git и статус GitHub.

| База | Состояние на момент передачи |
|---|---|
| v1.2.1 · код 5 | Опубликована (`Latest`), тег `v1.2.1` → `7c6d401` (`main`). Включает PR № 1, PR № 8 (изоляция ошибок `libtorrent`, #3) и PR № 9 (динамический диапазон годов и тесты, #4). SHA-256 APK: `49c60a107e25b0274945b2f47dc1f75138d10ecc57c7ad4dc71b6e307e1c646b`. |
| v1.2.0 · код 4 | Предыдущий релиз, `e234b21`. Контрольная база для проверки обновления без потери данных. |
| Инфраструктура | GitHub Actions (`Android`) зелёный на `main` (`51993310620`) и теге `v1.2.1` (`52045042223`). Локальная публикация выполнена через `scripts/release.ps1 -Publish -Version 1.2.1` с тем же сертификатом подписи. |

## Что проверено

- Чистая релизная сборка на `7c6d401` (`clean testDebugUnitTest lintDebug assembleRelease`): **32/32 JVM-теста** пройдено, `lintDebug` — 0 ошибок и 28 предупреждений.
- `apksigner` подтвердил совпадение сертификата с `v1.2.0` (`92bb8481469106e63b0064fa056657410d51b120b1ba75ffdf4d3f6438b9c8e5`), `aapt` подтвердил `com.dlna.rucinema` / `versionCode='5'` / `versionName='1.2.1'`.
- SHA-256 загруженного `RuCinema-TV-1.2.1.apk` совпал локально и в GitHub Release.
- Живая проверка на физической Xiaomi TV Box S (обновление поверх `1.2.0`, замеры старта HD/4K, быстрая смена серии и ротация кэша) остаётся открытой в [№ 2](https://github.com/deadcat76/rucinema-tv/issues/2) и [№ 3](https://github.com/deadcat76/rucinema-tv/issues/3).

## Продолжить

1. Выполнить живую проверку `RuCinema-TV-1.2.1.apk` на Xiaomi TV Box S по [№ 2](https://github.com/deadcat76/rucinema-tv/issues/2) и закрыть живую часть [№ 3](https://github.com/deadcat76/rucinema-tv/issues/3).
2. Последовательно реализовать следующие задачи из [ROADMAP.md](ROADMAP.md) отдельными ветками от `origin/main`: [№ 5](https://github.com/deadcat76/rucinema-tv/issues/5) (автотесты D-Pad) → [№ 6](https://github.com/deadcat76/rucinema-tv/issues/6) (разделение `MainViewModel`) → [№ 7](https://github.com/deadcat76/rucinema-tv/issues/7) (выбор серий).
3. Для параллельных задач вести оперативный статус в GitHub Issues и описании PR, не редактируя этот файл одновременно из двух сред.
