@echo off
chcp 65001 >nul
setlocal EnableExtensions

rem 所有路径相对脚本所在目录（%~dp0）解析，无本机绝对路径依赖
set "DEPLOY_DIR=%~dp0"
set "ENV_FILE=%DEPLOY_DIR%.env"
set "NO_PAUSE=0"

:parse_args
if "%~1"=="" goto :args_done
if /I "%~1"=="--no-pause" set "NO_PAUSE=1"
shift
goto :parse_args
:args_done

if not exist "%ENV_FILE%" (
    echo [ERROR] 未找到环境变量文件: "%ENV_FILE%"
    set "EXIT_CODE=1"
    goto :finish
)

pushd "%DEPLOY_DIR%"

echo ============================================================
echo   SimpleKtActor 集群有序优雅停服（按服务依赖逆序）
echo   顺序: portal/insight -^> game/room/slg -^> center -^> infra
echo   策略: 仅发送 SIGTERM 并等待进程彻底退出，严禁超时 SIGKILL 强杀
echo ============================================================
echo.

echo [1/5] 停止入口服与运维服（portal / insight），切断外部新流量...
call :graceful_stop_layer "portal insight"
if errorlevel 1 goto :stop_failed

echo [2/5] 停止业务节点（game1-2 / room1-2 / slg1-4），等待 SLG 全量刷盘与会话清理...
call :graceful_stop_layer "game1 game2 room1 room2 slg1 slg2 slg3 slg4"
if errorlevel 1 goto :stop_failed

echo [3/5] 停止中心服（center），等待 Actor 排空与 Nacos 注销...
call :graceful_stop_layer "center"
if errorlevel 1 goto :stop_failed

echo [4/5] 停止底层基础设施（nacos / redis / mongodb），等待持久化落盘完成...
call :graceful_stop_layer "nacos redis mongodb"
if errorlevel 1 goto :stop_failed

echo [5/5] 清理已停止的容器与默认网络...
docker compose down --remove-orphans
if errorlevel 1 (
    echo [ERROR] Docker Compose 清理容器与网络失败
    goto :stop_failed
)

popd
echo.
echo [SUCCESS] 集群已按依赖逆序全部优雅停止并完成清理！
set "EXIT_CODE=0"
goto :finish

:graceful_stop_layer
set "LAYER_SERVICES=%~1"
powershell -NoProfile -Command ^
    "$services = '%LAYER_SERVICES%'.Split(' ', [System.StringSplitOptions]::RemoveEmptyEntries);" ^
    "$ids = @(& docker compose ps -q --status running @services 2>$null | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne '' });" ^
    "if ($ids.Count -eq 0) { Write-Host '      [SKIP] 该层无运行中的容器'; exit 0 }" ^
    "$startAt = Get-Date;" ^
    "$tracked = @{};" ^
    "foreach ($id in $ids) {" ^
    "  $name = (& docker inspect --format '{{.Name}}' $id 2>$null | Out-String).Trim().TrimStart('/');" ^
    "  $tracked[$id] = @{ Name = $name; Done = $false };" ^
    "}" ^
    "& docker update --restart=no @ids | Out-Null;" ^
    "if ($LASTEXITCODE -ne 0) { Write-Host '      [ERROR] 关闭容器自动重启策略失败'; exit 1 }" ^
    "& docker kill --signal=SIGTERM @ids | Out-Null;" ^
    "if ($LASTEXITCODE -ne 0) { Write-Host '      [ERROR] 发送 SIGTERM 停服信号失败'; exit 1 }" ^
    "$lastReportSec = 0;" ^
    "while ($true) {" ^
    "  $pending = @();" ^
    "  foreach ($id in $ids) {" ^
    "    if ($tracked[$id].Done) { continue }" ^
    "    $info = (& docker inspect --format '{{.State.Status}}|{{.State.ExitCode}}' $id 2>$null | Out-String).Trim();" ^
    "    $parts = $info.Split('|');" ^
    "    $status = if ($parts.Count -ge 1) { $parts[0] } else { '' };" ^
    "    $exitCode = if ($parts.Count -ge 2) { $parts[1] } else { '' };" ^
    "    if ($status -eq '' -or $status -eq 'exited' -or $status -eq 'dead' -or $status -eq 'created') {" ^
    "      $tracked[$id].Done = $true;" ^
    "      $elapsed = [math]::Round(((Get-Date) - $startAt).TotalSeconds, 1);" ^
    "      Write-Host ('      [OK] ' + $tracked[$id].Name + ' 已停止 (exitCode=' + $exitCode + ', 耗时 ' + $elapsed + 's)');" ^
    "    } else {" ^
    "      $pending += $tracked[$id].Name;" ^
    "    }" ^
    "  }" ^
    "  if ($pending.Count -eq 0) { exit 0 }" ^
    "  $elapsedSec = [int][math]::Floor(((Get-Date) - $startAt).TotalSeconds);" ^
    "  if ($elapsedSec -ge $lastReportSec + 5) {" ^
    "    $lastReportSec = $elapsedSec;" ^
    "    Write-Host ('      [WAIT] 仍在等待优雅退出: ' + ($pending -join ', ') + ' (已等待 ' + $elapsedSec + 's)...');" ^
    "  }" ^
    "  Start-Sleep -Milliseconds 500;" ^
    "}"
exit /b %errorlevel%

:stop_failed
popd
set "EXIT_CODE=1"

:finish
if "%NO_PAUSE%"=="0" (
    echo.
    echo 按任意键结束脚本 . . .
    pause >nul
)
endlocal & exit /b %EXIT_CODE%
