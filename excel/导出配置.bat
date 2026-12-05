@echo off
chcp 65001 >nul
setlocal EnableExtensions

rem 所有路径均相对本脚本目录（%~dp0）解析，不写任何本机绝对路径
set "EXCEL_ROOT=%~dp0"
set "REPO_ROOT=%EXCEL_ROOT%.."
set "LUBAN_CONF=%EXCEL_ROOT%luban.conf"

if "%LUBAN_DLL%"=="" (
    set "LUBAN_DLL=%EXCEL_ROOT%Tools\Luban\Luban.dll"
)

set "SERVER_DATA_OUT=%REPO_ROOT%\server\common\src\main\resources\config\json"
set "SERVER_CODE_OUT=%REPO_ROOT%\server\common\src\main\java\game\common\xls"
set "CLIENT_DATA_OUT=%REPO_ROOT%\client\src\config\json"
set "CLIENT_CODE_OUT=%REPO_ROOT%\client\src\config\gen"

if not exist "%LUBAN_DLL%" (
    echo [ERROR] 未找到 Luban.dll: "%LUBAN_DLL%"
    echo         请将 Luban 放置于 excel\Tools\Luban\Luban.dll，或通过环境变量 LUBAN_DLL 指定路径
    exit /b 1
)

where dotnet >nul 2>&1
if errorlevel 1 (
    echo [ERROR] 未检测到 dotnet 运行时，请先安装 .NET 8 SDK/Runtime
    exit /b 1
)

if not exist "%SERVER_DATA_OUT%" mkdir "%SERVER_DATA_OUT%"
if not exist "%SERVER_CODE_OUT%" mkdir "%SERVER_CODE_OUT%"
if not exist "%CLIENT_DATA_OUT%" mkdir "%CLIENT_DATA_OUT%"
if not exist "%CLIENT_CODE_OUT%" mkdir "%CLIENT_CODE_OUT%"

pushd "%EXCEL_ROOT%"

echo [Luban] 1/2 正在导出服务端 JSON 数据与 Java/Kotlin 可调用代码...
dotnet "%LUBAN_DLL%" ^
    -t server ^
    -c java-json ^
    -d json ^
    --conf "%LUBAN_CONF%" ^
    -x outputDataDir="%SERVER_DATA_OUT%" ^
    -x outputCodeDir="%SERVER_CODE_OUT%"
if errorlevel 1 (
    echo [ERROR] 服务端配置导出失败
    popd
    exit /b 1
)

echo [Luban] 2/2 正在导出前端 JSON 数据与 TypeScript 代码...
dotnet "%LUBAN_DLL%" ^
    -t client ^
    -c typescript-json ^
    -d json ^
    --conf "%LUBAN_CONF%" ^
    -x outputDataDir="%CLIENT_DATA_OUT%" ^
    -x outputCodeDir="%CLIENT_CODE_OUT%"
if errorlevel 1 (
    echo [ERROR] 前端配置导出失败
    popd
    exit /b 1
)

popd
echo.
echo [SUCCESS] Luban 配置导出完成！
echo   服务端 JSON: %SERVER_DATA_OUT%
echo   服务端 Code: %SERVER_CODE_OUT%
echo   前端 JSON  : %CLIENT_DATA_OUT%
echo   前端 TS    : %CLIENT_CODE_OUT%
endlocal
