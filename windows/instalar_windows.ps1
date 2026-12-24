# Instalador único — Poké Ball Mouse para Windows
# 1) Crea entorno aislado (.venv) e instala bleak (respeta UV_CACHE_DIR si existe).
# 2) Configura inicio automático silencioso (pythonw.exe, sin ventana negra)
#    en la carpeta Startup del usuario actual (sin permisos de administrador).
# 3) Arranca el servicio en segundo plano de inmediato.

$ErrorActionPreference = "Stop"
$dir = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $dir

Write-Host "=== Poké Ball Mouse — Instalación automática para Windows ===" -ForegroundColor Cyan

# Buscar un Python real (evitar el alias vacío de Microsoft Store)
function Find-RealPython {
    foreach ($cmd in @("py", "python3", "python")) {
        $found = Get-Command $cmd -ErrorAction SilentlyContinue
        if ($found -and $found.Source -notmatch "WindowsApps") {
            return $found.Source
        }
    }
    $localPy = Get-ChildItem "$env:LOCALAPPDATA\Programs\Python\Python*\python.exe" -ErrorAction SilentlyContinue |
        Sort-Object FullName -Descending | Select-Object -First 1
    if ($localPy) { return $localPy.FullName }
    return $null
}

$py = Find-RealPython
$uv = Get-Command uv -ErrorAction SilentlyContinue

if ($uv) {
    Write-Host "Usando uv para crear .venv e instalar dependencias…" -ForegroundColor Green
    if (-not (Test-Path "$dir\.venv")) { & $uv.Source venv "$dir\.venv" }
    & $uv.Source pip install --python "$dir\.venv\Scripts\python.exe" -r "$dir\requirements.txt"
} elseif ($py) {
    Write-Host "Usando Python: $py" -ForegroundColor Green
    if (-not (Test-Path "$dir\.venv")) { & $py -m venv "$dir\.venv" }
    & "$dir\.venv\Scripts\python.exe" -m pip install --upgrade pip
    & "$dir\.venv\Scripts\python.exe" -m pip install -r "$dir\requirements.txt"
} else {
    Write-Host "No se encontró Python 3 instalado (solo el alias vacío de Microsoft Store)." -ForegroundColor Yellow
    Write-Host "Instálalo una sola vez con:" -ForegroundColor Yellow
    Write-Host "  winget install Python.Python.3.12" -ForegroundColor White
    Write-Host "Y luego vuelve a ejecutar este instalador." -ForegroundColor Yellow
    exit 1
}

$pythonw = "$dir\.venv\Scripts\pythonw.exe"
$script = "$dir\pokeball_windows.py"
$startupDir = [Environment]::GetFolderPath("Startup")
$lnkPath = Join-Path $startupDir "PokeballMouse.lnk"

$wsh = New-Object -ComObject WScript.Shell
$shortcut = $wsh.CreateShortcut($lnkPath)
$shortcut.TargetPath = $pythonw
$shortcut.Arguments = "`"$script`""
$shortcut.WorkingDirectory = $dir
$shortcut.Description = "Poké Ball Mouse — reconexión BLE automática en segundo plano"
$shortcut.Save()

Write-Host "Auto-inicio silencioso configurado en: $lnkPath" -ForegroundColor Green
Write-Host "Iniciando en segundo plano…" -ForegroundColor Cyan
Start-Process -FilePath $pythonw -ArgumentList "`"$script`"" -WorkingDirectory $dir

Write-Host ""
Write-Host "¡Listo! Presiona el botón rojo de tu Poké Ball Plus para conectarla." -ForegroundColor Green
Write-Host "Registro en vivo: $dir\pokeball_windows.log"
Write-Host "Para quitar el inicio automático: .\desinstalar_windows.ps1"
