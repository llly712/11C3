param(
    [Parameter(Mandatory = $true)][string]$Python,
    [string]$Dependencies = '',
    [string]$InnoCompiler = '',
    [switch]$SkipTests,
    [switch]$ReuseBinaries
)

$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
if ($Dependencies) { $env:PYTHONPATH = (Resolve-Path -LiteralPath $Dependencies).Path }
if (!(Test-Path -LiteralPath 'lumawindows/assets/luma.ico')) {
    & $Python design/make_icon.py
    if ($LASTEXITCODE) { throw 'Icon build failed.' }
}
if (!$SkipTests) {
    & $Python -X utf8 -m unittest discover -s tests -v
    if ($LASTEXITCODE) { throw 'Unit tests failed.' }
}

if ($ReuseBinaries) {
    if (!(Test-Path -LiteralPath 'dist/LumaWindows/LumaWindows.exe')) { throw 'An existing binary bundle is required.' }
    foreach ($folder in 'qml', 'assets') {
        $source = Join-Path $PSScriptRoot ("lumawindows/" + $folder)
        $destination = Join-Path $PSScriptRoot 'dist/LumaWindows/_internal/lumawindows'
        Copy-Item -LiteralPath $source -Destination $destination -Recurse -Force
    }
} else {
    $qtRoot = (& $Python -c 'from PySide6.QtCore import QLibraryInfo as Q; print(Q.path(Q.LibraryPath.QmlImportsPath))').Trim()
    if ($LASTEXITCODE -or !(Test-Path -LiteralPath $qtRoot)) { throw 'Qt Quick modules unavailable.' }
    $buildArgs = @(
        '--noconfirm', '--windowed', '--onedir', '--name', 'LumaWindows',
        '--workpath', '.build', '--specpath', '.build', '--distpath', 'dist',
        '--icon', (Join-Path $PSScriptRoot 'lumawindows/assets/luma.ico'),
        '--add-data', ((Join-Path $PSScriptRoot 'lumawindows/qml') + ':lumawindows/qml'),
        '--add-data', ((Join-Path $PSScriptRoot 'lumawindows/assets') + ':lumawindows/assets'),
        '--collect-submodules', 'winrt',
        '--hidden-import', 'bleak.backends.winrt.client',
        '--hidden-import', 'bleak.backends.winrt.scanner',
        '--hidden-import', 'serial.urlhandler.protocol_loop',
        '--additional-hooks-dir', (Join-Path $PSScriptRoot 'packaging/hooks'),
        '--collect-all', '_soundfile_data'
    )
    & $Python -X utf8 -m PyInstaller @buildArgs main.py
    if ($LASTEXITCODE) { throw 'PyInstaller failed.' }
}

Copy-Item -LiteralPath '使用说明.md' -Destination 'dist/LumaWindows/使用说明.md'
& $Python design/copy_licenses.py 'dist/LumaWindows/ThirdParty'
if ($LASTEXITCODE) { throw 'License collection failed.' }
$archive = Join-Path $PSScriptRoot 'dist/LumaWindows-Portable-x64.zip'
$stagedArchive = Join-Path $PSScriptRoot 'dist/.LumaWindows-Portable-staged.zip'
& tar.exe -a -c -f $stagedArchive -C (Join-Path $PSScriptRoot 'dist') 'LumaWindows'
if ($LASTEXITCODE) { throw 'Portable archive failed.' }
Move-Item -LiteralPath $stagedArchive -Destination $archive -Force
if ($InnoCompiler) {
    & $InnoCompiler '/FLumaWindows-Setup-staged' 'setup.iss'
    if ($LASTEXITCODE) { throw 'Installer build failed.' }
    Move-Item -LiteralPath 'dist/LumaWindows-Setup-staged.exe' -Destination 'dist/LumaWindows-Setup-x64.exe' -Force
}
