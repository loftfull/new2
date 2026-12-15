<#
.SYNOPSIS
    Кладёт на рабочий стол ярлык «Inspira», запускающий tools\desktop\Inspira.cmd.

.DESCRIPTION
    Ярлык указывает на файл внутри репозитория, а не на его копию: после
    git pull кнопка запускает уже обновлённый скрипт, ничего переустанавливать
    не нужно. Иконка берётся из inspira.ico, который make_icon.py рисует из
    настоящего adaptive-icon приложения.

    Скрипт проверяет результат, а не заявляет его: после сохранения ярлык
    открывается заново и его поля печатаются. Если файл не создался или поля
    не совпали, выход ненулевой.

.NOTES
    Файл сохранён в UTF-8 С BOM: Windows PowerShell 5.1 без BOM читает .ps1 в
    системной ANSI-кодировке и портит кириллицу. У .cmd правило обратное.
#>
$ErrorActionPreference = 'Stop'

$here   = $PSScriptRoot
$root   = Split-Path -Parent (Split-Path -Parent $here)
$target = Join-Path $here 'Inspira.cmd'
$icon   = Join-Path $here 'inspira.ico'
$name   = 'Inspira.lnk'

if (-not (Test-Path -LiteralPath $target)) {
    Write-Error "не найден $target - запускайте скрипт из рабочей копии репозитория"
    exit 1
}

$desktop = [Environment]::GetFolderPath('Desktop')
if ([string]::IsNullOrEmpty($desktop)) {
    Write-Error 'не удалось определить путь к рабочему столу'
    exit 1
}
$link = Join-Path $desktop $name

$shell = New-Object -ComObject WScript.Shell
$sc = $shell.CreateShortcut($link)
$sc.TargetPath       = $target
$sc.WorkingDirectory = $root
$sc.Description      = 'Собрать, установить и запустить Inspira на подключённом устройстве'
if (Test-Path -LiteralPath $icon) {
    $sc.IconLocation = "$icon,0"
} else {
    Write-Warning "иконки нет ($icon) - ярлык будет со стандартной. Создать: python tools\desktop\make_icon.py"
}
$sc.Save()

if (-not (Test-Path -LiteralPath $link)) {
    Write-Error "ярлык не создан: $link"
    exit 1
}
$check = $shell.CreateShortcut($link)
if ($check.TargetPath -ne $target) {
    Write-Error "ярлык создан, но указывает не туда: $($check.TargetPath)"
    exit 1
}

Write-Host ''
Write-Host 'Готово. На рабочем столе появилась кнопка:' -ForegroundColor Green
Write-Host "  файл:     $link"
Write-Host "  запускает $($check.TargetPath)"
Write-Host "  рабочая папка $($check.WorkingDirectory)"
if ($check.IconLocation) { Write-Host "  иконка:   $($check.IconLocation)" }
Write-Host ''
Write-Host 'Что делает кнопка: собирает APK (если его ещё нет), ставит его на'
Write-Host 'подключённый телефон или эмулятор и запускает приложение.'
exit 0
