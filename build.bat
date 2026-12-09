@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
title 宁事通 - 编译

where java >nul 2>nul
if errorlevel 1 (
  echo [错误] 没有检测到 java，请先安装 JDK 17 或更高版本。
  echo        安装后把 JDK 的 bin 目录加入 PATH，再重新运行。
  pause
  exit /b 1
)

if not exist "lib\sqlite-jdbc-3.46.1.3.jar" (
  echo [错误] 缺少 lib\sqlite-jdbc-3.46.1.3.jar，请确认 lib 目录完整。
  pause
  exit /b 1
)

if not exist "out" mkdir "out"

echo [1/2] 正在编译 Java 源码...
powershell -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $files = Get-ChildItem -Recurse -Filter *.java src | ForEach-Object { $_.FullName }; if ($files.Count -eq 0) { Write-Host '[错误] src 下没有找到 .java 文件'; exit 2 }; & javac -encoding UTF-8 -d out -cp 'lib/*' $files; exit $LASTEXITCODE"
if errorlevel 1 (
  echo.
  echo [失败] 编译未通过，请查看上面的错误信息。
  pause
  exit /b 1
)

echo [2/2] 编译完成：out\
echo.
echo 下一步：双击 启动系统.cmd，或运行 run.bat
exit /b 0
