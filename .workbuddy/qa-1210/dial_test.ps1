param([string]$dir = "top")

$a = "C:\android-sdk\platform-tools\adb.exe"

function Get-BallFrame {
    $out = & $a shell "dumpsys window windows | grep -B2 'ty=APPLICATION_OVERLAY' | grep -o '([0-9]*,[0-9]*)([0-9]*x[0-9]*)'"
    $frames = @()
    foreach ($line in $out) {
        if ($line -match '\((-?\d+),(-?\d+)\)\((\d+)x(\d+)\)') {
            $frames += [pscustomobject]@{
                X = [int]$matches[1]; Y = [int]$matches[2]
                W = [int]$matches[3]; H = [int]$matches[4]
            }
        }
    }
    return $frames | Where-Object { $_.W -gt 100 -and $_.W -eq $_.H } | Select-Object -First 1
}

$f = Get-BallFrame
if (-not $f) { "NO BALL WINDOW"; exit 1 }
"frame: ($($f.X),$($f.Y)) $($f.W)x$($f.H)"
$cx = $f.X + [int]($f.W / 2)
$cy = $f.Y + [int]($f.H / 2)
"center: $cx,$cy"

# 54dp offset at 440dpi => 148.5px
$off = 149
switch ($dir) {
    "top"    { $tx = $cx; $ty = $cy - $off }
    "bottom" { $tx = $cx; $ty = $cy + $off }
    "left"   { $tx = $cx - $off; $ty = $cy }
    "right"  { $tx = $cx + $off; $ty = $cy }
    "center" { $tx = $cx; $ty = $cy }
}
"tapping $dir at $tx,$ty"
& $a shell input tap $tx $ty
Start-Sleep -Seconds 2
& $a shell "dumpsys window displays | grep -m1 mCurrentRotation"
