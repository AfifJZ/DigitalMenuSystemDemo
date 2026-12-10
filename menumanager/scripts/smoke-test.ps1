<#
    Smoke test for a LOCAL running copy of the app, using fake data.

    It registers two fake organizations, signs in as each owner, sets up a
    branch for each, signs in as branch staff, adds fake menu items, places
    fake customer orders and walks every order through the kitchen. It also
    checks that one account cannot touch another account's data.

    Every run uses new random names, emails (@example.test) and passwords,
    so it can be run again and again. Passwords are never printed.

    Usage (app must be running, e.g. on port 8091):
        .\scripts\smoke-test.ps1 -BaseUrl http://localhost:8091

    Only point this at a local or test database: it creates real rows.
#>
param(
    [string]$BaseUrl = 'http://localhost:8080'
)

$ErrorActionPreference = 'Stop'
if ($BaseUrl -notmatch '^http://(localhost|127\.0\.0\.1)(:\d+)?$') {
    throw "Refusing to run against $BaseUrl. This script is for a local app only."
}

$work = Join-Path ([IO.Path]::GetTempPath()) ('dms-smoke-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $work | Out-Null
$script:pass = 0
$script:fail = 0
$run = Get-Random -Minimum 10000 -Maximum 99999

# ---------------------------------------------------------------------------
# helpers
# ---------------------------------------------------------------------------

function New-Secret {
    $chars = 'abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789'
    -join (1..14 | ForEach-Object { $chars[(Get-Random -Maximum $chars.Length)] })
}

function Write-Section([string]$title) {
    Write-Host ''
    Write-Host ('== ' + $title + ' ') -ForegroundColor Cyan
}

function Test-Check([string]$name, [bool]$ok, [string]$detail = '') {
    if ($ok) {
        $script:pass++
        Write-Host ('  PASS  ' + $name) -ForegroundColor Green
    } else {
        $script:fail++
        Write-Host ('  FAIL  ' + $name + $(if ($detail) { '  -> ' + $detail } else { '' })) -ForegroundColor Red
    }
}

function Get-FormBody([hashtable]$fields) {
    ($fields.GetEnumerator() | ForEach-Object {
        [uri]::EscapeDataString([string]$_.Key) + '=' + [uri]::EscapeDataString([string]$_.Value)
    }) -join '&'
}

# One HTTP call through curl.exe. Each "user" has its own cookie jar.
function Invoke-Http {
    param(
        [string]$Jar,
        [string]$Method = 'GET',
        [string]$Path,
        [hashtable]$Form,
        [string]$Json,
        [string[]]$Multipart
    )
    $out = Join-Path $work 'body.txt'
    $args = @('-s', '-o', $out, '-w', '%{http_code}|%{redirect_url}|%{content_type}', '-X', $Method)
    if ($Jar) { $args += @('-b', $Jar, '-c', $Jar) }
    if ($Form) {
        $file = Join-Path $work 'form.txt'
        [IO.File]::WriteAllText($file, (Get-FormBody $Form))
        $args += @('-H', 'Content-Type: application/x-www-form-urlencoded', '--data-binary', "@$file")
    }
    if ($Json) {
        $file = Join-Path $work 'json.txt'
        [IO.File]::WriteAllText($file, $Json)
        $args += @('-H', 'Content-Type: application/json', '--data-binary', "@$file")
    }
    foreach ($m in $Multipart) { $args += @('-F', $m) }
    $args += ($BaseUrl + $Path)

    $meta = (& curl.exe @args) -split '\|', 3
    $body = ''
    if (Test-Path $out) { $body = [IO.File]::ReadAllText($out, [Text.Encoding]::UTF8) }
    [pscustomobject]@{ Code = [int]$meta[0]; Location = $meta[1]; Type = $meta[2]; Body = $body }
}

function Get-Json($response) {
    try { return $response.Body | ConvertFrom-Json } catch { return $null }
}

function Get-FlashText([string]$jar) {
    $page = Invoke-Http -Jar $jar -Path '/manage/login'
    $m = [regex]::Match($page.Body, 'class="alert alert-(success|danger)[^"]*"[^>]*>([^<]*)<')
    if ($m.Success) { return $m.Groups[1].Value + ': ' + $m.Groups[2].Value }
    return ''
}

function Get-MenuItems([string]$branchId) {
    $page = Invoke-Http -Path ('/customer?branch=' + $branchId + '&table=1')
    $items = @()
    foreach ($m in [regex]::Matches($page.Body, 'data-id="(\d+)"\s+data-name="([^"]*)"\s+data-price="([^"]*)"')) {
        $items += [pscustomobject]@{
            Id = $m.Groups[1].Value
            Name = [Net.WebUtility]::HtmlDecode($m.Groups[2].Value)
            Price = [double]$m.Groups[3].Value
        }
    }
    return $items
}

function Get-Order([string]$id, [string]$token) {
    Get-Json (Invoke-Http -Path ('/api/order/' + $id + '?t=' + [uri]::EscapeDataString($token)))
}

# True when a billing page shows any of the orders (pending card, history
# row or refund button).
function Test-ShowsOrder([string]$body, $orderList) {
    foreach ($o in $orderList) {
        $id = [regex]::Escape($o.Id)
        if ($body -match ('value="' + $id + '"|Order #<span>' + $id + '</span>|openRefundModal\(' + $id + '\)|<td class="fw-bold[^"]*">#?' + $id + '</td>')) {
            return $true
        }
    }
    return $false
}

# True when a CSV export has a row for any of the orders.
function Test-CsvHasOrder([string]$body, $orderList) {
    foreach ($o in $orderList) {
        if ($body -match ('(?m)^' + [regex]::Escape($o.Id) + ',')) { return $true }
    }
    return $false
}

# The dashboard's chart data, parsed from its inline JSON.
function Get-DashboardData([string]$body) {
    $m = [regex]::Match($body, '<script id="dashboard-data" type="application/json">([^<]*)</script>')
    if (-not $m.Success) { return $null }
    try { return $m.Groups[1].Value | ConvertFrom-Json } catch { return $null }
}

# ---------------------------------------------------------------------------
# fake data
# ---------------------------------------------------------------------------

$dishes = @(
    @{ name = 'Nasi Goreng Kampung'; cat = 'Mains';   price = '9.90';  desc = 'Village style fried rice with anchovies' },
    @{ name = 'Mee Rebus';           cat = 'Mains';   price = '8.50';  desc = 'Yellow noodles in sweet potato gravy' },
    @{ name = 'Roti Canai';          cat = 'Snacks';  price = '2.00';  desc = 'Flaky flatbread with dhal' },
    @{ name = 'Kopi O Ais';          cat = 'Drinks';  price = '3.20';  desc = 'Iced black coffee' },
    @{ name = 'Cendol';              cat = 'Dessert'; price = '6.00';  desc = 'Shaved ice, coconut milk, palm sugar' }
)

$accounts = @()
foreach ($letter in 'A', 'B') {
    $accounts += [pscustomobject]@{
        Letter     = $letter
        OrgName    = "Smoke Org $letter $run"
        Email      = "owner.$($letter.ToLower()).$run@example.test"
        OrgPass    = New-Secret
        BranchName = "Smoke Branch $letter $run"
        BranchPass = New-Secret
        OwnerJar   = Join-Path $work "owner-$letter.txt"
        StaffJar   = Join-Path $work "staff-$letter.txt"
        BranchId   = $null
        Items      = @()
    }
}

Write-Host ("Smoke test against $BaseUrl (run $run)") -ForegroundColor White

# ---------------------------------------------------------------------------
Write-Section 'Public access is blocked for staff pages'
# ---------------------------------------------------------------------------
foreach ($p in '/staff', '/kitchen', '/chef', '/billing', '/manage', '/manage/branches') {
    $r = Invoke-Http -Path $p
    Test-Check "anonymous GET $p redirects to sign in" ($r.Code -eq 302 -and $r.Location -match '/manage/login') "$($r.Code) $($r.Location)"
}
foreach ($p in '/api/debug/menu', '/api/debug/branches', '/api/debug/orders') {
    $r = Invoke-Http -Path $p
    Test-Check "old debug endpoint $p is gone" ($r.Code -eq 404) "$($r.Code)"
}
$r = Invoke-Http -Method POST -Path '/kitchen/complete/1'
Test-Check 'anonymous POST /kitchen/complete redirects to sign in' ($r.Code -eq 302 -and $r.Location -match '/manage/login') "$($r.Code)"

# ---------------------------------------------------------------------------
Write-Section 'Register: bad input is rejected'
# ---------------------------------------------------------------------------
$probe = Join-Path $work 'probe.txt'
$a = $accounts[0]
$r = Invoke-Http -Jar $probe -Method POST -Path '/manage/register' -Form @{
    organizationName = $a.OrgName; email = $a.Email; password = $a.OrgPass; confirmPassword = $a.OrgPass }
$flash = Get-FlashText $probe
Test-Check 'register without accepting Terms is refused' ($flash -match 'danger: .*Terms') $flash

$r = Invoke-Http -Jar $probe -Method POST -Path '/manage/register' -Form @{
    organizationName = $a.OrgName; email = $a.Email; password = $a.OrgPass; confirmPassword = 'different-123'; acceptTerms = 'yes' }
$flash = Get-FlashText $probe
Test-Check 'register with mismatched passwords is refused' ($flash -match 'danger: .*match') $flash

# ---------------------------------------------------------------------------
Write-Section 'Register two fake organizations'
# ---------------------------------------------------------------------------
foreach ($acc in $accounts) {
    $r = Invoke-Http -Jar $acc.OwnerJar -Method POST -Path '/manage/register' -Form @{
        organizationName = $acc.OrgName; email = $acc.Email; password = $acc.OrgPass
        confirmPassword = $acc.OrgPass; acceptTerms = 'yes' }
    $flash = Get-FlashText $acc.OwnerJar
    Test-Check "register $($acc.OrgName)" ($flash -match '^success') $flash
}

$b = $accounts[1]
$r = Invoke-Http -Jar $probe -Method POST -Path '/manage/register' -Form @{
    organizationName = $a.OrgName; email = "other.$run@example.test"; password = 'secret-123'; confirmPassword = 'secret-123'; acceptTerms = 'yes' }
$flash = Get-FlashText $probe
Test-Check 'duplicate organization name is refused' ($flash -match '^danger') $flash

$r = Invoke-Http -Jar $probe -Method POST -Path '/manage/register' -Form @{
    organizationName = "Another Org $run"; email = $b.Email; password = 'secret-123'; confirmPassword = 'secret-123'; acceptTerms = 'yes' }
$flash = Get-FlashText $probe
Test-Check 'duplicate email is refused' ($flash -match '^danger') $flash

# ---------------------------------------------------------------------------
Write-Section 'Sign in'
# ---------------------------------------------------------------------------
$r = Invoke-Http -Jar $probe -Method POST -Path '/manage/login' -Form @{ accountName = $a.OrgName; password = 'wrong-password' }
$after = Invoke-Http -Jar $probe -Path '/manage'
Test-Check 'wrong password does not sign in' ($after.Code -eq 302 -and $after.Location -match '/manage/login') "$($after.Code)"

$r = Invoke-Http -Jar $probe -Method POST -Path '/manage/login' -Form @{ accountName = "No Such Org $run"; password = 'whatever-1' }
$after = Invoke-Http -Jar $probe -Path '/manage'
Test-Check 'unknown account does not sign in' ($after.Code -eq 302 -and $after.Location -match '/manage/login') "$($after.Code)"

foreach ($acc in $accounts) {
    $r = Invoke-Http -Jar $acc.OwnerJar -Method POST -Path '/manage/login' -Form @{ accountName = $acc.OrgName; password = $acc.OrgPass }
    Test-Check "owner $($acc.Letter) signs in" ($r.Code -eq 302 -and $r.Location -notmatch '/manage/login') "$($r.Code) $($r.Location)"

    $r = Invoke-Http -Jar $acc.OwnerJar -Method POST -Path '/manage/setup' -Form @{
        branchName = $acc.BranchName; location = 'Kuala Lumpur'; tableCount = '4'
        password = $acc.BranchPass; confirmPassword = $acc.BranchPass }
    $m = [regex]::Match($r.Location, '/manage/qr/(\d+)')
    $acc.BranchId = $m.Groups[1].Value
    Test-Check "owner $($acc.Letter) sets up a branch" ($m.Success) "$($r.Code) $($r.Location)"
}

# ---------------------------------------------------------------------------
Write-Section 'Owner pages'
# ---------------------------------------------------------------------------
foreach ($acc in $accounts) {
    $id = $acc.BranchId
    foreach ($p in '/manage', '/manage?period=weekly', '/manage?period=monthly', '/manage/branches', "/manage/branch/$id", "/manage/qr/$id", '/manage/profile') {
        $r = Invoke-Http -Jar $acc.OwnerJar -Path $p
        Test-Check "owner $($acc.Letter) GET $p" ($r.Code -eq 200) "$($r.Code) $($r.Location)"
    }
    $r = Invoke-Http -Jar $acc.OwnerJar -Path "/manage/qr/$id/image?table=1"
    Test-Check "owner $($acc.Letter) QR image is a PNG" ($r.Code -eq 200 -and $r.Type -match 'image/png') "$($r.Code) $($r.Type)"
    $r = Invoke-Http -Jar $acc.OwnerJar -Path '/kitchen'
    Test-Check "owner $($acc.Letter) is sent away from the kitchen page" ($r.Code -eq 302) "$($r.Code)"
}

$r = Invoke-Http -Jar $a.OwnerJar -Path "/manage/branch/$($b.BranchId)"
Test-Check "owner A cannot open owner B's branch" (-not ($r.Code -eq 200 -and $r.Body -match [regex]::Escape($b.BranchName))) "$($r.Code)"
$r = Invoke-Http -Jar $a.OwnerJar -Path "/manage/branches"
Test-Check "owner A's branch list does not show B's branch" ($r.Body -notmatch [regex]::Escape($b.BranchName))

# ---------------------------------------------------------------------------
Write-Section 'Branch staff: sign in and build a menu'
# ---------------------------------------------------------------------------
foreach ($acc in $accounts) {
    $r = Invoke-Http -Jar $acc.StaffJar -Method POST -Path '/manage/login' -Form @{ accountName = $acc.BranchName; password = $acc.BranchPass }
    Test-Check "branch staff $($acc.Letter) signs in" ($r.Code -eq 302 -and $r.Location -notmatch '/manage/login') "$($r.Code) $($r.Location)"

    foreach ($d in $dishes) {
        $r = Invoke-Http -Jar $acc.StaffJar -Method POST -Path '/staff/save' -Multipart @(
            "name=$($d.name)", "description=$($d.desc)", "price=$($d.price)", "category=$($d.cat)", 'status=AVAILABLE')
    }
    $acc.Items = @(Get-MenuItems $acc.BranchId)
    Test-Check "branch $($acc.Letter) menu has $($dishes.Count) fake dishes" ($acc.Items.Count -eq $dishes.Count) "found $($acc.Items.Count)"

    foreach ($p in '/staff', '/kitchen', '/billing', '/manage') {
        $r = Invoke-Http -Jar $acc.StaffJar -Path $p
        Test-Check "staff $($acc.Letter) GET $p" ($r.Code -eq 200) "$($r.Code) $($r.Location)"
    }
}

# Mark one dish sold out in branch A.
$soldOut = $a.Items | Where-Object { $_.Name -eq 'Cendol' }
$r = Invoke-Http -Jar $a.StaffJar -Path "/staff/status/$($soldOut.Id)?status=SOLD_OUT"
Test-Check 'old GET status link is refused (405)' ($r.Code -eq 405) "$($r.Code)"
$r = Invoke-Http -Jar $a.StaffJar -Method POST -Path "/staff/status/$($soldOut.Id)" -Form @{ status = 'SOLD_OUT' }
$menu = Invoke-Http -Path "/customer?branch=$($a.BranchId)&table=1"
Test-Check 'sold-out dish shows as not available' ($menu.Body -match 'Cendol is not available') ''
$available = @($a.Items | Where-Object { $_.Id -ne $soldOut.Id })

# ---------------------------------------------------------------------------
Write-Section 'Menu changes stay inside each account'
# ---------------------------------------------------------------------------
$target = $available[0]
$r = Invoke-Http -Jar $a.StaffJar -Method POST -Path "/staff/status/$($target.Id)" -Form @{ status = 'NOT_A_STATUS' }
Test-Check 'unknown status value is ignored' ((Invoke-Http -Path "/customer?branch=$($a.BranchId)&table=1").Body -match ('Add ' + [regex]::Escape($target.Name) + ' to order'))

$r = Invoke-Http -Jar $b.StaffJar -Method POST -Path "/staff/status/$($target.Id)" -Form @{ status = 'SOLD_OUT' }
Test-Check "branch B staff cannot mark branch A's dish sold out" ((Invoke-Http -Path "/customer?branch=$($a.BranchId)&table=1").Body -match ('Add ' + [regex]::Escape($target.Name) + ' to order'))

$r = Invoke-Http -Jar $b.OwnerJar -Method POST -Path "/staff/status/$($target.Id)" -Form @{ status = 'SOLD_OUT' }
Test-Check "owner B cannot mark branch A's dish sold out" ((Invoke-Http -Path "/customer?branch=$($a.BranchId)&table=1").Body -match ('Add ' + [regex]::Escape($target.Name) + ' to order'))

$r = Invoke-Http -Jar $b.StaffJar -Method POST -Path "/staff/delete/$($target.Id)"
Test-Check "branch B staff cannot delete branch A's dish" (@(Get-MenuItems $a.BranchId | Where-Object { $_.Id -eq $target.Id }).Count -eq 1)

$r = Invoke-Http -Jar $b.StaffJar -Method POST -Path '/staff/save' -Multipart @(
    "id=$($target.Id)", 'name=Overwritten', 'description=x', 'price=0.10', 'category=Mains')
$aNames = (Get-MenuItems $a.BranchId).Name
$bCount = @(Get-MenuItems $b.BranchId).Count
Test-Check "branch B staff cannot overwrite branch A's dish by id" (($aNames -contains $target.Name) -and ($aNames -notcontains 'Overwritten') -and $bCount -eq $dishes.Count) "B menu count $bCount"

$r = Invoke-Http -Jar $a.OwnerJar -Method POST -Path "/staff/status/$($target.Id)" -Form @{ status = 'PAUSED' }
Test-Check "owner A can pause a dish in their own branch" ((Invoke-Http -Path "/customer?branch=$($a.BranchId)&table=1").Body -match ([regex]::Escape($target.Name) + ' is not available'))
$r = Invoke-Http -Jar $a.OwnerJar -Method POST -Path "/staff/status/$($target.Id)" -Form @{ status = 'AVAILABLE' }

$r = Invoke-Http -Jar $a.StaffJar -Method POST -Path '/staff/save' -Multipart @(
    'name=Temporary Special', 'description=Deleted by the test', 'price=5.00', 'category=Specials', 'status=AVAILABLE')
$temp = Get-MenuItems $a.BranchId | Where-Object { $_.Name -eq 'Temporary Special' }
$r = Invoke-Http -Jar $a.StaffJar -Path "/staff/delete/$($temp.Id)"
Test-Check 'old GET delete link is refused (405)' ($r.Code -eq 405) "$($r.Code)"
$r = Invoke-Http -Jar $a.StaffJar -Method POST -Path "/staff/delete/$($temp.Id)"
Test-Check 'branch A staff can delete their own dish' (@(Get-MenuItems $a.BranchId | Where-Object { $_.Name -eq 'Temporary Special' }).Count -eq 0)

$r = Invoke-Http -Jar $a.StaffJar -Method POST -Path '/staff/save' -Multipart @(
    "id=$($target.Id)", "name=$($target.Name)", 'description=Edited by the test', "price=$($target.Price)", 'category=Mains')
Test-Check 'branch A staff can edit their own dish' ((Invoke-Http -Path "/customer?branch=$($a.BranchId)&table=1").Body -match 'Edited by the test')

# ---------------------------------------------------------------------------
Write-Section 'Fake customer orders (branch A)'
# ---------------------------------------------------------------------------
$orders = @()
$xss = '<script>alert(1)</script> extra chilli'
for ($i = 1; $i -le 6; $i++) {
    $lines = @()
    $expected = 0.0
    $picked = $available | Get-Random -Count (Get-Random -Minimum 1 -Maximum 4)
    foreach ($item in $picked) {
        $qty = Get-Random -Minimum 1 -Maximum 4
        $note = if ($i -eq 1) { $xss } else { '' }
        # price is a lie on purpose: the server must ignore it
        $lines += @{ id = $item.Id; name = 'FREE'; price = 0.01; quantity = $qty; note = $note }
        $expected += $item.Price * $qty
    }
    $table = Get-Random -Minimum 0 -Maximum 5
    $r = Invoke-Http -Method POST -Path "/api/order?paymentMethod=COUNTER&branchId=$($a.BranchId)&tableNumber=$table" -Json (ConvertTo-Json @($lines) -Compress)
    $data = Get-Json $r
    if ($data -and $data.ok) {
        $order = Get-Order $data.orderId $data.token
        $orders += [pscustomobject]@{ Id = [string]$data.orderId; Token = $data.token; Total = [double]$order.totalAmount }
        Test-Check ("order #{0} (table {1}) total RM {2:N2} uses menu prices" -f $data.orderId, $table, $expected) ([math]::Abs([double]$order.totalAmount - $expected) -lt 0.001) "server total $($order.totalAmount)"
    } else {
        Test-Check "order $i accepted" $false $r.Body
    }
}

$r = Invoke-Http -Method POST -Path "/api/order?paymentMethod=COUNTER&branchId=$($a.BranchId)&tableNumber=1" -Json ('[{"id":"' + $soldOut.Id + '","quantity":1}]')
Test-Check 'sold-out dish cannot be ordered' ($r.Code -eq 400) $r.Body
$r = Invoke-Http -Method POST -Path "/api/order?paymentMethod=COUNTER&branchId=$($a.BranchId)&tableNumber=1" -Json ('[{"id":"' + $b.Items[0].Id + '","quantity":1}]')
Test-Check "branch B's dish cannot be ordered at branch A" ($r.Code -eq 400) $r.Body
$r = Invoke-Http -Method POST -Path "/api/order?paymentMethod=COUNTER&branchId=$($a.BranchId)&tableNumber=99" -Json ('[{"id":"' + $available[0].Id + '","quantity":1}]')
Test-Check 'table number outside the branch is refused' ($r.Code -eq 400) $r.Body
$r = Invoke-Http -Method POST -Path "/api/order?paymentMethod=COUNTER&branchId=$($a.BranchId)&tableNumber=1" -Json ('[{"id":"' + $available[0].Id + '","quantity":500}]')
Test-Check 'silly quantity is refused' ($r.Code -eq 400) $r.Body
$r = Invoke-Http -Method POST -Path "/api/order?paymentMethod=COUNTER&branchId=$($a.BranchId)&tableNumber=1" -Json '[]'
Test-Check 'empty basket is refused' ($r.Code -eq 400) $r.Body

$o1, $o2, $o3, $o4 = $orders[0], $orders[1], $orders[2], $orders[3]
$r = Invoke-Http -Path "/api/order/$($o1.Id)"
Test-Check 'order status needs the private token' ($r.Code -eq 404)
$r = Invoke-Http -Path "/api/order/$($o1.Id)?t=wrong-token"
Test-Check 'wrong token is refused' ($r.Code -eq 404)
$r = Invoke-Http -Path "/order/$($o1.Id)?t=$($o1.Token)"
Test-Check 'order status page loads with token' ($r.Code -eq 200 -and $r.Body -match 'data-found="true"')

# ---------------------------------------------------------------------------
Write-Section 'Billing and kitchen (branch A staff)'
# ---------------------------------------------------------------------------
$billing = Invoke-Http -Jar $a.StaffJar -Path '/billing'
Test-Check 'billing lists the unpaid orders' (($orders | Where-Object { $billing.Body -match ('value="' + $_.Id + '"') }).Count -eq $orders.Count)
Test-Check 'billing names the signed-in branch' ($billing.Body -match [regex]::Escape($a.BranchName))

$billingB = Invoke-Http -Jar $b.StaffJar -Path '/billing'
Test-Check "branch B billing does not list branch A's unpaid orders" ($billingB.Code -eq 200 -and -not (Test-ShowsOrder $billingB.Body $orders)) "$($billingB.Code)"

$pendingA = $orders[5]
$r = Invoke-Http -Jar $b.StaffJar -Method POST -Path '/billing/sendToKitchen' -Form @{ orderId = $pendingA.Id }
Test-Check "branch B staff cannot send branch A's order to the kitchen" ((Get-Order $pendingA.Id $pendingA.Token).status -eq 'UPFRONT_PAYMENT')
$r = Invoke-Http -Jar $b.OwnerJar -Method POST -Path '/billing/sendToKitchen' -Form @{ orderId = $pendingA.Id }
Test-Check "owner B cannot send branch A's order to the kitchen" ((Get-Order $pendingA.Id $pendingA.Token).status -eq 'UPFRONT_PAYMENT')
$r = Invoke-Http -Jar $b.StaffJar -Method POST -Path '/billing/finalize' -Form @{ orderId = $pendingA.Id; finalPrice = '0.01'; staffNote = 'x' }
Test-Check "branch B staff cannot finalize branch A's order" ((Get-Order $pendingA.Id $pendingA.Token).status -eq 'UPFRONT_PAYMENT')

foreach ($o in $o1, $o2, $o3, $o4) {
    $r = Invoke-Http -Jar $a.StaffJar -Method POST -Path '/billing/sendToKitchen' -Form @{ orderId = $o.Id }
}
Test-Check 'paid orders move to the kitchen' ((Get-Order $o4.Id $o4.Token).status -eq 'KITCHEN')

$queue = (Invoke-Http -Path "/api/queue-count?branchId=$($a.BranchId)").Body
Test-Check 'branch A kitchen queue shows 4 orders' ($queue.Trim() -eq '4') "queue=$queue"
$queueB = (Invoke-Http -Path "/api/queue-count?branchId=$($b.BranchId)").Body
Test-Check 'branch B queue is not affected' ($queueB.Trim() -eq '0') "queue=$queueB"
Test-Check 'last order sees 3 orders ahead' ((Get-Order $o4.Id $o4.Token).ordersAhead -eq 3)

$kitchen = Invoke-Http -Jar $a.StaffJar -Path '/kitchen'
Test-Check 'kitchen escapes a customer note with HTML' ($kitchen.Body -notmatch '<script>alert\(1\)</script>' -and $kitchen.Body -match '&lt;script&gt;')
$chef = Invoke-Http -Jar $a.StaffJar -Path '/chef'
Test-Check 'chef display (staff A) shows the order and escapes the note' ($chef.Code -eq 200 -and $chef.Body -match ('#<span>' + $o1.Id + '</span>') -and $chef.Body -notmatch '<script>alert\(1\)</script>')
$chefB = Invoke-Http -Jar $b.StaffJar -Path '/chef'
Test-Check "chef display (staff B) does not show branch A orders" ($chefB.Code -eq 200 -and $chefB.Body -notmatch ('#<span>' + $o1.Id + '</span>'))
$chefOwner = Invoke-Http -Jar $a.OwnerJar -Path '/chef'
Test-Check 'owner is sent away from the chef display' ($chefOwner.Code -eq 302) "$($chefOwner.Code)"

$kitchenB = Invoke-Http -Jar $b.StaffJar -Path '/kitchen'
Test-Check "branch B kitchen does not show branch A orders" ($kitchenB.Body -notmatch ('Order #<span>' + $o1.Id + '</span>'))

$r = Invoke-Http -Jar $a.StaffJar -Path "/kitchen/complete/$($o1.Id)"
Test-Check 'old GET kitchen link is refused (405)' ($r.Code -eq 405) "$($r.Code)"

$r = Invoke-Http -Jar $b.StaffJar -Method POST -Path "/kitchen/complete/$($o3.Id)"
Test-Check "branch B staff cannot finish branch A's order" ((Get-Order $o3.Id $o3.Token).status -eq 'KITCHEN')

$r = Invoke-Http -Jar $a.StaffJar -Method POST -Path "/kitchen/prepare/$($o1.Id)"
$s = Get-Order $o1.Id $o1.Token
Test-Check 'start preparing: customer sees "preparing"' ($s.status -eq 'KITCHEN' -and $s.preparing -eq $true)
Test-Check 'queue position unchanged while an order is being prepared' ((Get-Order $o4.Id $o4.Token).ordersAhead -eq 3)

$r = Invoke-Http -Jar $a.StaffJar -Method POST -Path "/kitchen/complete/$($o1.Id)"
Test-Check 'mark ready: customer sees COMPLETED' ((Get-Order $o1.Id $o1.Token).status -eq 'COMPLETED')
Test-Check 'queue position drops after an order is ready' ((Get-Order $o4.Id $o4.Token).ordersAhead -eq 2)

$r = Invoke-Http -Jar $a.StaffJar -Method POST -Path "/kitchen/cancel/$($o2.Id)"
Test-Check 'cancel: customer sees CANCELLED' ((Get-Order $o2.Id $o2.Token).status -eq 'CANCELLED')
$r = Invoke-Http -Jar $a.StaffJar -Method POST -Path "/kitchen/dismiss/$($o2.Id)"
Test-Check 'dismiss: order archived' ((Get-Order $o2.Id $o2.Token).status -eq 'ARCHIVED')

# ---------------------------------------------------------------------------
Write-Section 'Refunds'
# ---------------------------------------------------------------------------
$r = Invoke-Http -Method POST -Path "/api/order/$($o3.Id)/refund-request" -Json '{"reason":"wrong dish"}'
Test-Check 'refund request needs the token' ($r.Code -eq 404)
$r = Invoke-Http -Method POST -Path "/api/order/$($orders[4].Id)/refund-request?t=$($orders[4].Token)" -Json '{"reason":"x"}'
Test-Check 'unpaid order cannot ask for a refund' ($r.Code -eq 400)

$r = Invoke-Http -Method POST -Path "/api/order/$($o3.Id)/refund-request?t=$($o3.Token)" -Json '{"reason":"wrong dish"}'
Test-Check 'customer asks for a refund' ((Get-Order $o3.Id $o3.Token).status -eq 'REFUND_REQUESTED')
$kitchen = Invoke-Http -Jar $a.StaffJar -Path '/kitchen'
Test-Check 'kitchen shows the refund reason' ($kitchen.Body -match 'wrong dish')
$r = Invoke-Http -Jar $a.StaffJar -Method POST -Path "/kitchen/refund/deny/$($o3.Id)"
Test-Check 'deny refund: order back in the kitchen' ((Get-Order $o3.Id $o3.Token).status -eq 'KITCHEN')

$r = Invoke-Http -Method POST -Path "/api/order/$($o1.Id)/refund-request?t=$($o1.Token)" -Json '{"reason":"cold food"}'
$r = Invoke-Http -Jar $a.StaffJar -Method POST -Path "/kitchen/refund/deny/$($o1.Id)"
Test-Check 'deny refund on a finished order keeps it COMPLETED' ((Get-Order $o1.Id $o1.Token).status -eq 'COMPLETED')
$r = Invoke-Http -Method POST -Path "/api/order/$($o1.Id)/refund-request?t=$($o1.Token)" -Json '{"reason":"cold food"}'
$r = Invoke-Http -Jar $a.StaffJar -Method POST -Path "/kitchen/refund/approve/$($o1.Id)"
Test-Check 'approve refund: customer sees REFUNDED' ((Get-Order $o1.Id $o1.Token).status -eq 'REFUNDED')

# ---------------------------------------------------------------------------
Write-Section 'Reports'
# ---------------------------------------------------------------------------
$r = Invoke-Http -Jar $a.StaffJar -Path '/billing/export'
Test-Check 'daily billing export downloads' ($r.Code -eq 200 -and $r.Body.Length -gt 0) "$($r.Code) $($r.Type)"
$r = Invoke-Http -Jar $a.OwnerJar -Path '/manage/export'
Test-Check 'owner dashboard export downloads' ($r.Code -eq 200 -and $r.Body.Length -gt 0) "$($r.Code) $($r.Type)"
$r = Invoke-Http -Jar $a.OwnerJar -Path '/manage'
Test-Check 'owner dashboard still renders with orders' ($r.Code -eq 200)

# ---------------------------------------------------------------------------
Write-Section "Organization B never sees organization A's sales"
# ---------------------------------------------------------------------------
# Paid / refunded branch A orders by now: o1 REFUNDED, o3 and o4 KITCHEN.
$paidA = @($o1, $o3, $o4)

$billingA = Invoke-Http -Jar $a.StaffJar -Path '/billing'
Test-Check "branch A billing history shows branch A's paid orders" (Test-ShowsOrder $billingA.Body $paidA)
$billingB = Invoke-Http -Jar $b.StaffJar -Path '/billing'
Test-Check "branch B billing (pending and history) shows no branch A order" ($billingB.Code -eq 200 -and -not (Test-ShowsOrder $billingB.Body $orders))

$r = Invoke-Http -Jar $b.StaffJar -Method POST -Path '/billing/refund' -Form @{ orderId = $o3.Id; staffNote = 'not yours' }
Test-Check "branch B staff cannot refund branch A's order" ((Get-Order $o3.Id $o3.Token).status -eq 'KITCHEN')

$r = Invoke-Http -Jar $a.StaffJar -Path '/billing/export'
Test-Check "branch A billing export has branch A's orders" (Test-CsvHasOrder $r.Body $paidA)
$r = Invoke-Http -Jar $b.StaffJar -Path '/billing/export'
Test-Check "branch B billing export has no branch A order" ($r.Code -eq 200 -and -not (Test-CsvHasOrder $r.Body $orders)) "$($r.Code)"
$r = Invoke-Http -Jar $b.OwnerJar -Path '/billing/export'
Test-Check 'owner billing export is refused (owners use the dashboard export)' ($r.Code -eq 403) "$($r.Code)"

$r = Invoke-Http -Jar $a.OwnerJar -Path '/manage/export'
Test-Check "owner A dashboard export has branch A's orders" (Test-CsvHasOrder $r.Body $paidA)
$r = Invoke-Http -Jar $b.OwnerJar -Path '/manage/export'
Test-Check "owner B dashboard export has no branch A order" ($r.Code -eq 200 -and -not (Test-CsvHasOrder $r.Body $orders)) "$($r.Code)"
$r = Invoke-Http -Jar $b.OwnerJar -Path "/manage/export?branchId=$($a.BranchId)"
Test-Check "owner B cannot export branch A by id" ($r.Code -eq 403) "$($r.Code)"
$r = Invoke-Http -Jar $b.StaffJar -Path '/manage/export'
Test-Check "branch B staff dashboard export has no branch A order" ($r.Code -eq 200 -and -not (Test-CsvHasOrder $r.Body $orders)) "$($r.Code)"

foreach ($p in '/manage', '/manage?period=weekly', '/manage?period=monthly') {
    $dataA = Get-DashboardData (Invoke-Http -Jar $a.OwnerJar -Path $p).Body
    Test-Check "owner A overview $p has branch A's sales" ($dataA -and @($dataA.chartData).Count -gt 0)
    foreach ($jar in $b.OwnerJar, $b.StaffJar) {
        $who = if ($jar -eq $b.OwnerJar) { 'owner B' } else { 'staff B' }
        $page = Invoke-Http -Jar $jar -Path $p
        $dataB = Get-DashboardData $page.Body
        Test-Check "$who overview $p shows no sales (none of branch A's)" ($dataB -and @($dataB.chartData).Count -eq 0 -and @($dataB.bestCategoryData).Count -eq 0 -and $page.Body -match 'No sales (data )?yet') "$($page.Code)"
    }
}

# ---------------------------------------------------------------------------
Write-Section 'Sign out'
# ---------------------------------------------------------------------------
foreach ($acc in $accounts) {
    $r = Invoke-Http -Jar $acc.StaffJar -Path '/manage/logout'
    if ($r.Code -eq 405) { $r = Invoke-Http -Jar $acc.StaffJar -Method POST -Path '/manage/logout' }
    $after = Invoke-Http -Jar $acc.StaffJar -Path '/staff'
    Test-Check "staff $($acc.Letter) is signed out" ($after.Code -eq 302 -and $after.Location -match '/manage/login') "$($after.Code)"
}

# ---------------------------------------------------------------------------
Remove-Item -Recurse -Force $work
Write-Host ''
$color = if ($script:fail -eq 0) { 'Green' } else { 'Red' }
Write-Host ("Result: {0} passed, {1} failed" -f $script:pass, $script:fail) -ForegroundColor $color
Write-Host ("Fake accounts created this run: Smoke Org A $run, Smoke Org B $run (emails @example.test)") -ForegroundColor DarkGray
if ($script:fail -gt 0) { exit 1 }
