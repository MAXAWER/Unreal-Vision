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
    $description = 'Spatial desktop for Nreal Air / XREAL Air AR glasses on Android: up to six virtual monitors and free windows that stay in place, snapping, session restore, mouse, keyboard, gamepad, head and voice control, 3D video, VR player. No root, no Shizuku. Пространственный компьютер из телефона и AR-очков.'
    $topics = 'android,android-app,kotlin,nreal,nreal-air,xreal,xreal-air,ar-glasses,smart-glasses,augmented-reality,virtual-display,virtual-monitor,multi-monitor,launcher,head-tracking,air-mouse,desktop-mode,second-screen,displayport-alt-mode,3dof'
    gh repo edit $repo --description $description --homepage 'https://maxawer.github.io/Unreal-Vision/' --enable-issues --add-topic $topics
    if ($LASTEXITCODE -eq 0) { Write-Host 'OK' -ForegroundColor Green } else { Write-Host 'Не получилось (см. сообщение выше).' -ForegroundColor Red }

    Step 'Сайт проекта (GitHub Pages из папки /docs)'
    gh api -X POST "repos/$repo/pages" -f "source[branch]=$branch" -f "source[path]=/docs" *> $null
    if ($LASTEXITCODE -ne 0) { gh api -X PUT "repos/$repo/pages" -f "source[branch]=$branch" -f "source[path]=/docs" *> $null }
    if ($LASTEXITCODE -eq 0) { Write-Host 'OK: https://maxawer.github.io/Unreal-Vision/ (появится через 1-2 минуты)' -ForegroundColor Green } else { Write-Host 'Pages не включились: Settings -> Pages -> Branch' $branch '/docs' -ForegroundColor Yellow }

    Step 'Релиз v0.7.0 с APK'
    gh release view v0.7.0 --repo $repo *> $null
    if ($LASTEXITCODE -eq 0) {
        Write-Host 'Релиз v0.7.0 уже есть.' -ForegroundColor Green
    } else {
        $tmp = Join-Path $env:TEMP 'unreal-vision-release'
        New-Item -ItemType Directory -Force $tmp | Out-Null
        $apk = Join-Path $tmp 'UnrealVision-0.7.0.apk'
        Invoke-WebRequest -UseBasicParsing "https://github.com/$repo/raw/$branch/dist/UnrealVision-0.7.0.apk" -OutFile $apk
        $notes = Join-Path $tmp 'release-notes.md'
        $text = @'
**Unreal Vision 0.7.0 «Рабочий стол»** — пространственный компьютер из Android-смартфона и AR-очков **Nreal Air / XREAL Air**.

### Что нового
- Один рабочий стол вместо шести режимов: до шести экранов и отдельные окна вокруг вас, половины и четверти экрана, как на компьютере.
- Всё возвращается на место после отключения очков, закрытия приложения и перезагрузки телефона.
- Кнопка блокировки гасит только телефон, очки продолжают.
- Мышь, клавиатура, геймпад, кнопки очков, голова и голос (если его включить) работают вместе, без переключения.
- Немного 6DoF: окна отвечают на поворот головы вокруг шеи и на наклоны, если телефон стоит на столе и видит лицо.
- Простые настройки с поиском, первая настройка в три шага, матовое стекло и движения на пружинах.

Полный список — в [истории версий](https://github.com/maxawer/unreal-vision/blob/claude/cool-knuth-f6zdde/CHANGELOG.md).

### Установка
Скачайте `UnrealVision-0.7.0.apk` ниже и установите (Android 11+). Ставится поверх предыдущих версий. Сборка подписана публичным отладочным ключом.

---
**English:** a spatial desktop for Nreal Air / XREAL Air AR glasses on Android — up to six virtual monitors and free windows that stay in place and come back, mouse, keyboard, gamepad, head and voice control, a little 6DoF, 3D video, a VR player. No root, no Shizuku. Download the APK below (Android 11+).
'@
        [IO.File]::WriteAllText($notes, $text, (New-Object System.Text.UTF8Encoding $false))
        gh release create v0.7.0 $apk --repo $repo --target $branch --title 'Unreal Vision 0.7.0 — «Рабочий стол»' --notes-file $notes --latest
        if ($LASTEXITCODE -eq 0) { Write-Host 'OK' -ForegroundColor Green } else { Write-Host 'Релиз не создан (см. сообщение выше).' -ForegroundColor Red }
    }

    Step 'Готово'
    Write-Host 'Последний шаг вручную (у GitHub нет для него команды): Settings -> General -> Social preview -> Edit -> Upload an image -> docs/images/social-preview.png (скачать: https://github.com/maxawer/unreal-vision/raw/claude/cool-knuth-f6zdde/docs/images/social-preview.png)'
    Start-Process "https://github.com/$repo/settings"

}
