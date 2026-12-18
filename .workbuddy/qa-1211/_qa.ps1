$adb = "C:\android-sdk\platform-tools\adb.exe"
$qa  = "E:\projects\ScreenRotator3\.workbuddy\qa-1211"

function Adb { param([Parameter(ValueFromRemainingArguments=$true)]$a) & $adb @a 2>&1 }

function Shot {
    param([string]$Name, [int]$Scale = 45)
    & $adb shell screencap -p /sdcard/_q.png | Out-Null
    $dst = Join-Path $qa "$Name.png"
    & $adb pull /sdcard/_q.png $dst | Out-Null
    $jpg = Join-Path $qa "${Name}_s.jpg"
    $py = "from PIL import Image;im=Image.open(r'$dst');im=im.convert('RGB');im.thumbnail((1080,1080),Image.LANCZOS);im.save(r'$jpg',quality=82)"
    & python -c $py 2>&1 | ForEach-Object { Write-Output "PY: $_" }
    Write-Output "SHOT $dst"
}

function Ui {
    param([string]$Name)
    & $adb shell uiautomator dump /sdcard/_u.xml | Out-Null
    $dst = Join-Path $qa "$Name.xml"
    & $adb pull /sdcard/_u.xml $dst | Out-Null
    Write-Output "UI $dst"
}

function Tap { param([int]$X, [int]$Y) & $adb shell input tap $X $Y | Out-Null; Write-Output "TAP $X,$Y" }

function Rot {
    # 当前屏幕旋转与请求方向
    $out = & $adb shell dumpsys window 2>&1 | Select-String -Pattern "cur=|mCurrentRotation|mLastOrientation" | Select-Object -First 3
    $out | ForEach-Object { $_.ToString().Trim() }
}

function Deg {
    $line = & $adb shell dumpsys window displays 2>&1 | Select-String "mDisplayRotation" | Select-Object -First 1
    if ($line -match "mDisplayRotation=ROTATION_(\d+)") { "ROTATION_" + $matches[1] } else { "UNKNOWN" }
}

function TopActivity {
    & $adb shell dumpsys activity activities 2>&1 | Select-String "ResumedActivity" | Select-Object -First 1
}
