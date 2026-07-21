$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

Add-Type @'
using System.Runtime.InteropServices;

public static class PaperExecutionState
{
    [DllImport("kernel32.dll", SetLastError = true)]
    public static extern uint SetThreadExecutionState(uint executionState);
}
'@

$executionStateContinuous = [uint32]2147483648
$executionStateSystemRequired = [uint32]1
$paperExecutionState = $executionStateContinuous -bor $executionStateSystemRequired

try {
    if ([PaperExecutionState]::SetThreadExecutionState($paperExecutionState) -eq 0) {
        throw 'Windows sleep prevention could not be enabled.'
    }

    & .\gradlew.bat run '--args=--paper=true --paper-market=FUTURES --symbols=BTCUSDT,ETHUSDT,BNBUSDT,SOLUSDT,XRPUSDT,DOGEUSDT --timeframe=15m --max-bars=96' '--console=plain' *>> 'logs\paper-console.log'
}
finally {
    [void][PaperExecutionState]::SetThreadExecutionState($executionStateContinuous)
}
