# Unreal Vision: GitHub setup in one command (description, topics, site, release).
# Run in PowerShell:
#   irm https://raw.githubusercontent.com/maxawer/unreal-vision/claude/cool-knuth-f6zdde/tools/setup-github.ps1 | iex
& {
    $repo = 'maxawer/unreal-vision'
    $branch = 'claude/cool-knuth-f6zdde'

    function Step($text) { Write-Host ''; Write-Host "== $text" -ForegroundColor Cyan }

    # Just installed with winget: this window does not see the new PATH yet, so look where it goes.
    if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
        $env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' + [Environment]::GetEnvironmentVariable('Path', 'User')
        foreach ($dir in @("$env:ProgramFiles\GitHub CLI", "${env:ProgramFiles(x86)}\GitHub CLI", "$env:LOCALAPPDATA\Programs\GitHub CLI")) {
            if (Test-Path (Join-Path $dir 'gh.exe')) { $env:Path = "$dir;$env:Path" }
        }
    }
    if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
        Write-Host 'GitHub CLI не найден. Установка: winget install --id GitHub.cli' -ForegroundColor Yellow
        Write-Host 'Затем закройте и снова откройте PowerShell и запустите скрипт ещё раз.'
        return
    }
    gh auth status *> $null
    if ($LASTEXITCODE -ne 0) {
        Step 'Вход в GitHub (откроется браузер)'
        gh auth login --web --git-protocol https
        if ($LASTEXITCODE -ne 0) { Write-Host 'Вход не выполнен.' -ForegroundColor Red; return }
    }

    Step 'Описание, сайт и теги'
    $description = 'Android launcher & multi-monitor desktop for Nreal Air / XREAL Air AR glasses: up to 6 virtual monitors, Windows-like windows & taskbar, 3DoF head-tracked screen, touchpad, air mouse, hands-free head control. No root, no Shizuku. Лаунчер и мультидисплей для AR-очков XREAL / Nreal Air.'
    $topics = 'android,android-app,kotlin,nreal,nreal-air,xreal,xreal-air,ar-glasses,smart-glasses,augmented-reality,virtual-display,virtual-monitor,multi-monitor,launcher,head-tracking,air-mouse,desktop-mode,second-screen,displayport-alt-mode,3dof'
    gh repo edit $repo --description $description --homepage 'https://maxawer.github.io/unreal-vision/' --enable-issues --add-topic $topics
    if ($LASTEXITCODE -eq 0) { Write-Host 'OK' -ForegroundColor Green } else { Write-Host 'Не получилось (см. сообщение выше).' -ForegroundColor Red }

    Step 'Сайт проекта (GitHub Pages из папки /docs)'
    gh api -X POST "repos/$repo/pages" -f "source[branch]=$branch" -f "source[path]=/docs" *> $null
    if ($LASTEXITCODE -ne 0) { gh api -X PUT "repos/$repo/pages" -f "source[branch]=$branch" -f "source[path]=/docs" *> $null }
    if ($LASTEXITCODE -eq 0) { Write-Host 'OK: https://maxawer.github.io/unreal-vision/ (появится через 1-2 минуты)' -ForegroundColor Green } else { Write-Host 'Pages не включились: Settings -> Pages -> Branch' $branch '/docs' -ForegroundColor Yellow }

    Step 'Релиз v0.5.0 с APK'
    gh release view v0.5.0 --repo $repo *> $null
    if ($LASTEXITCODE -eq 0) {
        Write-Host 'Релиз v0.5.0 уже есть.' -ForegroundColor Green
    } else {
        $tmp = Join-Path $env:TEMP 'unreal-vision-release'
        New-Item -ItemType Directory -Force $tmp | Out-Null
        $apk = Join-Path $tmp 'UnrealVision-0.5.0.apk'
        Invoke-WebRequest -UseBasicParsing "https://github.com/$repo/raw/$branch/dist/UnrealVision-0.5.0.apk" -OutFile $apk
        $notes = Join-Path $tmp 'release-notes.md'
        $text = @'
**Unreal Vision 0.5.0 «Параллакс»** — лаунчер, мультидисплей и пульт для AR-очков **Nreal Air / XREAL Air** на Android.

### Что нового
- Полностью переработанный интерфейс «Параллакс»: светлая и ночная темы на телефоне, отдельная тёмная тема для очков, векторные значки, новый главный экран и пульт.
- Мультидисплей: до 6 виртуальных мониторов дугой, плоско, в два ряда или столбиком; формы 16:9, 9:16, 21:9, 4:3, 1:1; окна как в Windows и панель задач с «Пуском» на каждом экране; курсор переходит между экранами.
- Встроенный доступ без root и Shizuku: сопряжение с отладкой по Wi‑Fi самого телефона, затем работа без Wi‑Fi до перезагрузки; журнал шагов для диагностики.
- Управление: тачпад с жестами от краёв, аэромышь, указка головой (кивок — нажатие, покачать — назад), защита от касаний в кармане.

Подробно — в [CHANGES-RU.md](https://github.com/maxawer/unreal-vision/blob/claude/cool-knuth-f6zdde/CHANGES-RU.md) и [README](https://github.com/maxawer/unreal-vision#readme).

### Установка
Скачайте `UnrealVision-0.5.0.apk` ниже и установите (Android 11+). Ставится поверх предыдущих версий. Сборка подписана публичным отладочным ключом.

---
**English:** Android app for Nreal Air / XREAL Air AR glasses — launcher, up to six virtual monitors with Windows-like windows and taskbar, 3DoF head-tracked screen, touchpad, air mouse, hands-free head pointer. No root, no Shizuku. Download the APK below (Android 11+).
'@
        [IO.File]::WriteAllText($notes, $text, (New-Object System.Text.UTF8Encoding $false))
        gh release create v0.5.0 $apk --repo $repo --target $branch --title 'Unreal Vision 0.5.0 — «Параллакс»' --notes-file $notes --latest
        if ($LASTEXITCODE -eq 0) { Write-Host 'OK' -ForegroundColor Green } else { Write-Host 'Релиз не создан (см. сообщение выше).' -ForegroundColor Red }
    }

    Step 'Готово'
    Write-Host 'Последний шаг вручную (у GitHub нет для него команды): Settings -> General -> Social preview -> Edit -> Upload an image -> docs/images/social-preview.png (скачать: https://github.com/maxawer/unreal-vision/raw/claude/cool-knuth-f6zdde/docs/images/social-preview.png)'
    Start-Process "https://github.com/$repo/settings"

}
