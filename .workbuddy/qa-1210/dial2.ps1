param([string]$node = "left")
$a = "C:\android-sdk\platform-tools\adb.exe"

# open dial
& $a shell input tap 995 1080 | Out-Null
Start-Sleep -Milliseconds 900

$line = & $a shell "dumpsys window windows | grep -m1 -E '\)\(550x550\)'"
if (-not $line) { "NO EXPANDED DIAL"; exit 1 }
if ($line -notmatch '\((\d+),(\d+)\)\(550x550\)') { "PARSE FAIL: $line"; exit 1 }
$px = [int]$matches[1]; $py = [int]$matches[2]
$cx = $px + 275; $cy = $py + 275
"dial frame ($px,$py) center ($cx,$cy)"

$off = 149
$map = @{ top = @(0,-$off); bottom = @(0,$off); left = @(-$off,0); right = @($off,0); center = @(0,0) }
$d = $map[$node]
$tx = $cx + $d[0]; $ty = $cy + $d[1]
"tap $node at ($tx,$ty)"
& $a shell input tap $tx $ty
Start-Sleep -Seconds 2
& $a shell "dumpsys window displays | grep -m1 mCurrentRotation"
& $a shell "dumpsys window windows | grep -m1 'or=SCREEN_ORIENTATION'"
