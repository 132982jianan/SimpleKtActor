@echo off
chcp 65001 >nul
setlocal EnableExtensions EnableDelayedExpansion

set "SCRIPT_DIR=%~dp0"
set "ROOT_DIR=%SCRIPT_DIR%.."
set "CLIENT_DIR=%ROOT_DIR%\client"
set "PROTO_CLIENT_DIR=%SCRIPT_DIR%client"
set "OUT_DIR=%CLIENT_DIR%\src\proto"

if not exist "%OUT_DIR%" (
    mkdir "%OUT_DIR%"
)

set "PROTO_FILES="
for /f "delims=" %%F in ('dir /b /on "%PROTO_CLIENT_DIR%\*.proto" 2^>nul') do (
    set "PROTO_FILES=!PROTO_FILES! "%PROTO_CLIENT_DIR%\%%F""
)

if "!PROTO_FILES!"=="" (
    echo [protobuf] 未在 "%PROTO_CLIENT_DIR%" 下找到任何 .proto 文件
    exit /b 1
)

echo [protobuf] 正在自动扫描并导出 protobuf/client/*.proto 为静态 JS/TS 代码...

pushd "%CLIENT_DIR%"
if not exist "node_modules\.bin\pbjs.cmd" (
    echo [protobuf] 未检测到 protobufjs-cli，请先在 client 目录执行 npm install
    popd
    exit /b 1
)

call npx pbjs -t static-module -w es6 --keep-case -o "%OUT_DIR%\game_proto.js" !PROTO_FILES!
if errorlevel 1 (
    echo [protobuf] pbjs 导出失败
    popd
    exit /b 1
)

call npx pbts -o "%OUT_DIR%\game_proto.d.ts" "%OUT_DIR%\game_proto.js"
if errorlevel 1 (
    echo [protobuf] pbts 类型声明生成失败
    popd
    exit /b 1
)

popd
echo [protobuf] 导出完成: %OUT_DIR%\game_proto.js ^& game_proto.d.ts
endlocal
