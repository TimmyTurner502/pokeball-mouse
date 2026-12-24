# Desinstalador — quita el auto-inicio y detiene el proceso en segundo plano
$startupDir = [Environment]::GetFolderPath("Startup")
$lnkPath = Join-Path $startupDir "PokeballMouse.lnk"

if (Test-Path $lnkPath) {
    Remove-Item -Force $lnkPath
    Write-Host "Auto-inicio eliminado: $lnkPath" -ForegroundColor Green
} else {
    Write-Host "No había acceso directo de auto-inicio." -ForegroundColor Yellow
}

Get-CimInstance Win32_Process |
    Where-Object { $_.CommandLine -match "pokeball_windows\.py" } |
    ForEach-Object {
        Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue
        Write-Host "Proceso detenido (PID $($_.ProcessId))." -ForegroundColor Green
    }

Write-Host "Listo."
