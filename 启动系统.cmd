@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
title 宁事通 - 启动

where java >nul 2>nul
if errorlevel 1 (
  echo.
  echo   [错误] 没有检测到 Java。
  echo   请安装 JDK 17 或更高版本，安装后重试。
  echo.
  pause
  exit /b 1
)

rem 已经在运行就直接开浏览器
powershell -NoProfile -Command "try { $r = Invoke-WebRequest -Uri 'http://127.0.0.1:8088/api/health' -UseBasicParsing -TimeoutSec 2; if ($r.StatusCode -eq 200) { exit 0 } } catch { }; exit 1"
if not errorlevel 1 (
  echo 服务已经在运行，正在打开浏览器...
  start "" "http://127.0.0.1:8088/"
  exit /b 0
)

if not exist "out\edu\nbu\campusqa\App.class" (
  echo 首次运行，正在编译...
  call build.bat
  if errorlevel 1 exit /b 1
)

echo 正在启动服务...
start "宁事通服务" cmd /c run.bat

echo 等待服务就绪（最多 20 秒）...
powershell -NoProfile -Command "$ok=$false; for($i=0;$i -lt 40;$i++){ try { $r=Invoke-WebRequest -Uri 'http://127.0.0.1:8088/api/health' -UseBasicParsing -TimeoutSec 1; if($r.StatusCode -eq 200){ $ok=$true; break } } catch { }; Start-Sleep -Milliseconds 500 }; if($ok){ exit 0 } else { exit 1 }"
if errorlevel 1 (
  echo.
  echo   [提示] 服务没有在 20 秒内就绪。
  echo   1. 看"宁事通服务"窗口里的报错；
  echo   2. 看 server.err.log；
  echo   3. 8088 可能被占用，可改用：set CQA_PORT=8090 后重新运行。
  echo.
  pause
  exit /b 1
)

start "" "http://127.0.0.1:8088/"
echo.
echo 已启动：http://127.0.0.1:8088/
echo 关闭"宁事通服务"窗口即可停止。
timeout /t 3 >nul
exit /b 0
