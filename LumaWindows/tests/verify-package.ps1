param(
    [Parameter(Mandatory = $true)][string]$AudioFixtures
)

$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
$fixturePath = (Resolve-Path -LiteralPath $AudioFixtures).Path
$fixtures = @(Get-ChildItem -LiteralPath $fixturePath -File |
    Where-Object { $_.Extension -in '.wav', '.flac', '.mp3' } |
    Sort-Object Extension | ForEach-Object { '"' + $_.FullName + '"' })
if ($fixtures.Count -ne 3) { throw 'Provide one WAV, one FLAC and one MP3.' }
$appId = '{E7F50B72-6A50-48D2-92D8-10037AF5649F}_is1'
$appKey = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\$appId"
if (Test-Path -LiteralPath $appKey) { throw 'An existing LumaWindows installation uses the test AppId.' }

$root = Join-Path $env:TEMP ('LumaWindows-PackageTest-' + [guid]::NewGuid().ToString('N'))
$package = (Resolve-Path -LiteralPath 'dist/LumaWindows-Portable-x64.zip').Path
$installer = (Resolve-Path -LiteralPath 'dist/LumaWindows-Setup-x64.exe').Path
$install = Join-Path $root 'installed'
$data = Join-Path $root 'userdata'
New-Item -ItemType Directory -Force $root,$data | Out-Null
$env:PATH = "$env:SystemRoot\System32;$env:SystemRoot"
Remove-Item Env:PYTHONPATH,Env:PYTHONHOME,Env:QT_PLUGIN_PATH,Env:QML_IMPORT_PATH -ErrorAction SilentlyContinue

function Invoke-Checked {
    param([string]$Executable, [string[]]$Arguments)
    $job = Start-Process -FilePath $Executable -ArgumentList $Arguments -PassThru -WindowStyle Hidden
    if (!$job.WaitForExit(90000)) {
        $job.Kill()
        throw "Timed out: $Executable"
    }
    if ($job.ExitCode -ne 0) { throw "$Executable returned $($job.ExitCode)" }
}

& tar.exe -xf $package -C $root
if ($LASTEXITCODE -ne 0) { throw 'Could not unpack portable ZIP.' }
$portable = Join-Path $root 'LumaWindows\LumaWindows.exe'
Invoke-Checked $portable @('--smoke', ('--data-dir="' + $data + '"'))
Invoke-Checked $portable (@('--decode-check') + $fixtures + @('--data-dir', ('"' + $data + '"')))
$userFile = Join-Path $data 'preserve-test.luma'
[IO.File]::WriteAllText($userFile, 'local test score')
$checksum = (Get-FileHash -LiteralPath $userFile).Hash

$setupArgs = @('/VERYSILENT','/SUPPRESSMSGBOXES','/NORESTART',
               ('/DIR="' + $install + '"'), ('/LOG="' + (Join-Path $root 'install.log') + '"'))
try {
    Invoke-Checked $installer $setupArgs
    Invoke-Checked (Join-Path $install 'LumaWindows.exe') @('--smoke', ('--data-dir="' + $data + '"'))
    Invoke-Checked $installer $setupArgs
    if ((Get-FileHash -LiteralPath $userFile).Hash -ne $checksum) { throw 'User score changed during update.' }
} finally {
    $uninstaller = Join-Path $install 'unins000.exe'
    if (Test-Path -LiteralPath $uninstaller) {
        Invoke-Checked $uninstaller @('/VERYSILENT','/SUPPRESSMSGBOXES','/NORESTART')
    }
}
if ((Get-FileHash -LiteralPath $userFile).Hash -ne $checksum) { throw 'User score changed during uninstall.' }
Get-Content -LiteralPath (Join-Path $data 'LumaWindows.log') -Encoding UTF8
Write-Output 'Portable launch, packaged audio decode, install, update and uninstall passed.'
