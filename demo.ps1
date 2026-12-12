# TurfSlot live demo: .\demo.ps1   (app must be running on :8080)
$B = 'http://localhost:8080'
$ErrorActionPreference = 'Stop'
function Call($method, $path, $body, $token, $key) {
    $h = @{}
    if ($token) { $h['Authorization'] = "Bearer $token" }
    if ($key) { $h['Idempotency-Key'] = $key }
    $json = if ($body) { $body | ConvertTo-Json } else { $null }
    try {
        $r = Invoke-WebRequest -UseBasicParsing -Method $method -Uri "$B$path" -Headers $h -ContentType 'application/json' -Body $json
        return @{ code = [int]$r.StatusCode; body = ($r.Content | ConvertFrom-Json); headers = $r.Headers }
    } catch {
        $resp = $_.Exception.Response
        $txt = (New-Object IO.StreamReader($resp.GetResponseStream())).ReadToEnd()
        return @{ code = [int]$resp.StatusCode; body = ($txt | ConvertFrom-Json); headers = $resp.Headers }
    }
}
function Step($t) { Write-Host "`n=== $t ===" -ForegroundColor Cyan }
function User($name, $role) {
    $phone = '9' + (Get-Random -Minimum 100000000 -Maximum 999999999)
    (Call POST '/api/auth/register' @{ name = $name; phone = $phone; password = 'password123'; role = $role }).body.accessToken
}

Step '1. Owner, captain and 2 friends register'
$owner = User 'Owner Ravi' 'TURF_OWNER'
$cap = User 'Captain Karthick' 'PLAYER'
$f1 = User 'Friend Arun' 'PLAYER'
$f2 = User 'Friend Bala' 'PLAYER'
$f3 = User 'Friend Chandru' 'PLAYER'
Write-Host 'JWT tokens received for 5 users'

Step '2. Owner creates a turf and a Saturday 18:00-19:00 slot (peak pricing)'
$turf = (Call POST '/api/turfs' @{ name = 'KPR Arena'; location = 'Coimbatore'; basePricePerHour = 1200 } $owner).body
$sat = (Get-Date).AddDays(7 - [int](Get-Date).DayOfWeek + 6).ToString('yyyy-MM-dd')
$slot = (Call POST "/api/turfs/$($turf.id)/slots" @{ date = $sat; startTime = '18:00'; endTime = '19:00' } $owner).body
Write-Host "Turf #$($turf.id) base Rs.1200/h -> slot #$($slot.id) on $sat costs Rs.$($slot.price) (1.3x weekend peak)"

Step '3. Captain holds the slot (15 min) for 3 players'
$bk = (Call POST '/api/bookings' @{ slotId = $slot.id; minPlayers = 2; maxPlayers = 3 } $cap).body
Write-Host "Booking #$($bk.id) status=$($bk.status) invite=$($bk.inviteCode) share=Rs.$($bk.shareAmount)"

Step '4. Someone else tries to hold the SAME slot'
$r = Call POST '/api/bookings' @{ slotId = $slot.id; minPlayers = 2; maxPlayers = 3 } $f3
Write-Host "HTTP $($r.code): $($r.body.message)" -ForegroundColor Yellow

Step '5. Friends join with the invite code; a 4th is told to use the waitlist'
foreach ($t in @($f1, $f2)) { $j = Call POST '/api/bookings/join' @{ inviteCode = $bk.inviteCode } $t; Write-Host "join -> HTTP $($j.code)" }
$r = Call POST '/api/bookings/join' @{ inviteCode = $bk.inviteCode } $f3
Write-Host "4th player -> HTTP $($r.code): $($r.body.message)" -ForegroundColor Yellow

Step '6. Captain pays, then DOUBLE TAPS with the same Idempotency-Key'
$k = [guid]::NewGuid().ToString()
$p1 = Call POST "/api/bookings/$($bk.id)/pay" $null $cap $k
$p2 = Call POST "/api/bookings/$($bk.id)/pay" $null $cap $k
Write-Host "1st: HTTP $($p1.code) payment #$($p1.body.id) Rs.$($p1.body.amount) $($p1.body.status)"
Write-Host "2nd: HTTP $($p2.code) payment #$($p2.body.id) replayed=$($p2.headers['Idempotent-Replayed'])  (no second charge)"

Step '7. Friends pay -> booking auto-confirms'
foreach ($t in @($f1, $f2)) { $p = Call POST "/api/bookings/$($bk.id)/pay" $null $t ([guid]::NewGuid().ToString()); Write-Host "pay -> Rs.$($p.body.amount) $($p.body.status)" }
$d = (Call GET "/api/bookings/$($bk.id)" $null $cap).body
Write-Host "Booking status=$($d.booking.status) collected=Rs.$($d.collected) remaining=Rs.$($d.remaining)" -ForegroundColor Green
$d.participants | ForEach-Object { Write-Host "   user #$($_.userId): $($_.status)" }

Step '8. Brute-force login protection (rate limit)'
$codes = 1..11 | ForEach-Object { (Call POST '/api/auth/login' @{ phone = '9000000000'; password = 'wrongpass1' }).code }
Write-Host "11 wrong logins -> $($codes -join ' ')" -ForegroundColor Yellow

Write-Host "`nDone. Check the app terminal for [NOTIFY] BOOKING_CONFIRMED lines (outbox relay, within 5 s)." -ForegroundColor Green
