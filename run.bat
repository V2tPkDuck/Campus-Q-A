@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
title 宁事通 - 服务窗口（关闭此窗口即停止）

where java >nul 2>nul
if errorlevel 1 (
  echo [错误] 没有检测到 java，请先安装 JDK 17 或更高版本。
  pause
  exit /b 1
)

if not exist "out\edu\nbu\campusqa\App.class" (
  echo 还没有编译，先执行 build.bat ...
  call build.bat
  if errorlevel 1 exit /b 1
)

echo.
echo ============================================================
echo   宁事通 · 校园事务问答系统（Java 版）
echo   地址：http://127.0.0.1:8088/
echo   账号：20230001 / jwc01 / review01，密码 123456
echo   关闭本窗口即停止服务
echo ============================================================
echo.

powershell -NoProfile -ExecutionPolicy Bypass -Command "$p = Start-Process -FilePath 'java' -ArgumentList '-Dfile.encoding=UTF-8','-Dsun.stdout.encoding=UTF-8','-Dsun.stderr.encoding=UTF-8','-cp','out;lib/*','edu.nbu.campusqa.App' -WorkingDirectory (Get-Location).Path -RedirectStandardOutput 'server.out.log' -RedirectStandardError 'server.err.log' -NoNewWindow -PassThru; $p.Id | Set-Content 'server.pid'; Write-Host ('服务进程 PID：' + $p.Id); $p.WaitForExit()"

echo.
echo 服务已停止。
pause
