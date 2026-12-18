param(
    [Parameter(Mandatory = $true)][string]$Action,
    [string]$Name,
    [string]$Value,
    [int]$X = 0,
    [int]$Y = 0,
    [int]$X2 = 0,
    [int]$Y2 = 0,
    [int]$Ms = 300
)

$ErrorActionPreference = 'Stop'
$adb = 'C:\android-sdk\platform-tools\adb.exe'
$dev = 'a766eaed'
$full = 'E:\projects\_ScreenRotator3_qa_edge_1218'
$small = 'E:\projects\ScreenRotator3\.workbuddy\qa-1218-edge'

function Adb {
    & $adb -s $dev @args 2>&1
}

switch ($Action) {
    'shot' {
        & $adb -s $dev shell screencap -p /sdcard/_q.png | Out-Null
        $dst = Join-Path $full "$Name.png"
        & $adb -s $dev pull /sdcard/_q.png $dst | Out-Null
        $jpg = Join-Path $small "$Name.jpg"
        $py = "from PIL import Image;im=Image.open(r'$dst').convert('RGB');im.thumbnail((760,760),Image.LANCZOS);im.save(r'$jpg',quality=80)"
        & python -c $py
        Write-Output "SHOT $dst"
    }
    'ui' {
        & $adb -s $dev shell uiautomator dump /sdcard/_u.xml | Out-Null
        $dst = Join-Path $small "$Name.xml"
        & $adb -s $dev pull /sdcard/_u.xml $dst | Out-Null
        Write-Output "UI $dst"
    }
    'tap' {
        & $adb -s $dev shell input tap $X $Y | Out-Null
        Write-Output "TAP $X,$Y"
    }
    'swipe' {
        & $adb -s $dev shell input swipe $X $Y $X2 $Y2 $Ms | Out-Null
        Write-Output "SWIPE $X,$Y -> $X2,$Y2 ${Ms}ms"
    }
    'key' {
        & $adb -s $dev shell input keyevent $Value | Out-Null
        Write-Output "KEY $Value"
    }
    'start' {
        $out = & $adb -s $dev shell "am start -W -n $Value" 2>&1
        $out | ForEach-Object { $_.ToString().Trim() }
    }
    'force' {
        & $adb -s $dev shell am force-stop $Value | Out-Null
        Write-Output "FORCE-STOP $Value"
    }
    'deg' {
        $line = & $adb -s $dev shell "dumpsys window | grep -E 'mDisplayRotation|mCurrentRotation|cur='" 2>&1 | Select-Object -First 6
        $line | ForEach-Object { $_.ToString().Trim() }
    }
    'focus' {
        $out = & $adb -s $dev shell "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'" 2>&1 | Select-Object -First 4
        $out | ForEach-Object { $_.ToString().Trim() }
    }
    'log' {
        $out = & $adb -s $dev logcat -d -v brief 2>&1 |
            Select-String -Pattern 'screenrotator|AndroidRuntime|FATAL|WindowInsetsController|NullPointerException' |
            Select-Object -Last 40
        if ($out) { $out | ForEach-Object { $_.ToString() } } else { 'NO MATCHING LOG' }
    }
    'clearlog' {
        & $adb -s $dev logcat -c | Out-Null
        Write-Output 'LOGCAT CLEARED'
    }
    default {
        Write-Output "unknown action: $Action"
    }
}
