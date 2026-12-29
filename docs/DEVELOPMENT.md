# Переход между Codex и Antigravity

Открой корень Git-копии с AGENTS.md и gradlew. Для последовательной работы на одном ПК достаточно одной копии. Закрой предыдущую активную задачу агента перед передачей. На другом ПК сначала клонируй репозиторий.

```sh
git clone https://github.com/deadcat76/rucinema-tv.git
cd rucinema-tv
git fetch origin --tags
git branch -avv
git switch release/1.2.1
git status -sb
git log -3 --oneline
```

Команда switch выше нужна только для продолжения 1.2.1 до слияния. Для обычной задачи выбери main и обнови чистую копию через `git pull --ff-only`. Ветки feature/*, fix/*, refactor/*, experiment/* и release/* отправляй через PR. Перед открытием PR проверь `git diff --stat origin/main...HEAD`. Слияние выполняй после проверки CI и ручных сценариев.

## Параллельная работа

```sh
git fetch origin
git worktree add ../rucinema-tv-catalog -b feature/catalog origin/main
git worktree list
```

Если нужна ещё не слитая 1.2.1, используй origin/release/1.2.1 как базу и ветку назначения PR. Открой соседний каталог в другой IDE. Не меняй одну ветку сразу в двух рабочих папках. Выдели каждому отдельный AVD или договорись об очереди. После слияния проверь статус и удали только чистый worktree командой git worktree remove с его путём.

## Сборка

Установи JDK 17, Android SDK Platform 37.1, Build Tools 36.0.0, NDK 28.2.13676358, Platform Tools. Задай JAVA_HOME и ANDROID_HOME либо sdk.dir в локальном local.properties для Gradle. Для эмулятора нужны Android Emulator, образ TV и AVD MiBoxS_TV. Первый запуск Gradle требует сети.

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
& "$env:ANDROID_HOME/emulator/emulator.exe" -list-avds
& "$env:ANDROID_HOME/emulator/emulator.exe" -avd MiBoxS_TV
```

На Linux используй ./gradlew. Команды установки и отладки в [TESTING.md](TESTING.md).

## Передача задачи

В GitHub Issues зафиксируй критерий готовности и ветку. В PR заполни шаблон. Проверь `git status -sb` и совпадение `git rev-parse HEAD` с удалённой веткой после push. Не рассчитывай на доступ другой среды к переписке, stash или локальным APK.

Стартовая фраза для любой среды — «Прочитай AGENTS.md, проверь ветку, состояние и последний PR. Продолжи с первого непроверенного шага без выпуска версии».
