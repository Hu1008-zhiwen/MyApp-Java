# LinkChat 端到端冒烟测试脚本
# 用法：先启动服务（java -jar target/linkchat-1.0.0.jar），再执行：pwsh scripts/smoke-test.ps1
param(
    [string]$BaseUrl = "http://localhost:8080"
)

$ErrorActionPreference = "Stop"
$script:passed = 0
$script:failed = 0

function Assert-True([bool]$condition, [string]$name) {
    if ($condition) {
        $script:passed++
        Write-Host "  [PASS] $name" -ForegroundColor Green
    } else {
        $script:failed++
        Write-Host "  [FAIL] $name" -ForegroundColor Red
    }
}

function Invoke-Api {
    param([string]$Method, [string]$Path, $Body, [string]$Token)
    $headers = @{}
    if ($Token) { $headers["Authorization"] = "Bearer $Token" }
    $params = @{
        Method      = $Method
        Uri         = "$BaseUrl$Path"
        Headers     = $headers
        ContentType = "application/json; charset=utf-8"
    }
    if ($null -ne $Body) {
        $params["Body"] = [System.Text.Encoding]::UTF8.GetBytes(($Body | ConvertTo-Json -Depth 8 -Compress))
    }
    Invoke-RestMethod @params
}

function Connect-Ws([string]$Token) {
    $ws = [System.Net.WebSockets.ClientWebSocket]::new()
    $cts = [System.Threading.CancellationTokenSource]::new(5000)
    $url = "$BaseUrl/ws?token=$Token".Replace("http://", "ws://")
    $null = $ws.ConnectAsync([Uri]$url, $cts.Token).GetAwaiter().GetResult()
    return $ws
}

function Send-Ws($Ws, $Payload) {
    $bytes = [System.Text.Encoding]::UTF8.GetBytes(($Payload | ConvertTo-Json -Compress -Depth 6))
    $cts = [System.Threading.CancellationTokenSource]::new(5000)
    $segment = [System.ArraySegment[byte]]::new($bytes)
    $null = $Ws.SendAsync($segment, [System.Net.WebSockets.WebSocketMessageType]::Text, $true, $cts.Token).GetAwaiter().GetResult()
}

# 注意：.NET 的 ClientWebSocket 在取消 pending 的 ReceiveAsync 时会中止连接，
# 因此这里不取消接收任务，而是超时后保留 pending task 供下次调用复用。
$script:pendingReceives = @{}

function Receive-Ws($Ws, [int]$WaitMs = 1500) {
    $messages = @()
    $deadline = [DateTime]::Now.AddMilliseconds($WaitMs)
    try {
        while ($true) {
            if (-not $script:pendingReceives.ContainsKey($Ws)) {
                $buffer = [byte[]]::new(65536)
                $segment = [System.ArraySegment[byte]]::new($buffer)
                $task = $Ws.ReceiveAsync($segment, [System.Threading.CancellationToken]::None)
                $script:pendingReceives[$Ws] = @{ Task = $task; Buffer = $buffer; Segment = $segment }
            }
            $entry = $script:pendingReceives[$Ws]
            $remain = [int]($deadline - [DateTime]::Now).TotalMilliseconds
            if ($remain -lt 0) { break }
            if (-not $entry.Task.Wait($remain)) { break }
            $result = $entry.Task.Result
            $script:pendingReceives.Remove($Ws)
            if ($result.MessageType -eq [System.Net.WebSockets.WebSocketMessageType]::Close) { break }
            $json = [System.Text.Encoding]::UTF8.GetString($entry.Buffer, 0, $result.Count) | ConvertFrom-Json
            $messages += $json
            if ([DateTime]::Now -ge $deadline) { break }
        }
    } catch {
        # 连接已关闭/中止时结束读取
    }
    return $messages
}

Write-Host "== LinkChat 端到端冒烟测试 ($BaseUrl) ==" -ForegroundColor Cyan
$suffix = Get-Random -Minimum 10000 -Maximum 99999
$userA = "alice_$suffix"
$userB = "bob_$suffix"
$userC = "carol_$suffix"

# ---------- 1. 注册 / 登录 / 当前用户 ----------
Write-Host "`n[1] 注册 / 登录 / 当前用户"
$regA = Invoke-Api POST "/api/auth/register" @{ username = $userA; nickname = "爱丽丝"; password = "123456" }
$regB = Invoke-Api POST "/api/auth/register" @{ username = $userB; nickname = "鲍勃"; password = "123456" }
Assert-True ($regA.token -and $regA.user.id -gt 0) "注册用户 A ($userA)"
Assert-True ($regB.token -and $regB.user.id -gt 0) "注册用户 B ($userB)"
$tokenA = $regA.token; $tokenB = $regB.token
$idA = $regA.user.id; $idB = $regB.user.id

$me = Invoke-Api GET "/api/auth/me" $null $tokenA
Assert-True ($me.nickname -eq "爱丽丝") "GET /api/auth/me 返回当前用户"

$loginA = Invoke-Api POST "/api/auth/login" @{ username = $userA; password = "123456" }
Assert-True ($loginA.token -and $loginA.user.id -eq $idA) "A 使用用户名密码登录成功"

$badLogin = $false
try { $null = Invoke-Api POST "/api/auth/login" @{ username = $userA; password = "wrong-pass" } } catch { $badLogin = ([int]$_.Exception.Response.StatusCode -eq 401) }
Assert-True $badLogin "错误密码登录被拒绝（401）"

# ---------- 2. 搜索用户 ----------
Write-Host "`n[2] 搜索用户"
$search = @(Invoke-Api GET "/api/users/search?keyword=$userB" $null $tokenA)
Assert-True ($search.Count -ge 1 -and $search[0].relation -eq "none") "A 搜索到 B，关系为 none"

# ---------- 3. 好友申请 / 接受 ----------
Write-Host "`n[3] 好友申请 / 接受"
$fr = Invoke-Api POST "/api/friends/requests" @{ userId = $idB } $tokenA
Assert-True ($fr.status -eq "PENDING") "A 向 B 发送好友申请"
$reqs = @(Invoke-Api GET "/api/friends/requests" $null $tokenB)
Assert-True ($reqs.Count -eq 1 -and $reqs[0].from.id -eq $idA) "B 收到 1 条好友申请"
$null = Invoke-Api POST "/api/friends/requests/$($reqs[0].id)/accept" $null $tokenB
$friendsA = @(Invoke-Api GET "/api/friends" $null $tokenA)
$friendsB = @(Invoke-Api GET "/api/friends" $null $tokenB)
Assert-True (@($friendsA.id) -contains $idB) "A 的好友列表包含 B"
Assert-True (@($friendsB.id) -contains $idA) "B 的好友列表包含 A"

# ---------- 4. 创建群聊 ----------
Write-Host "`n[4] 创建群聊"
$group = Invoke-Api POST "/api/groups" @{ name = "测试群$suffix"; memberIds = @($idB) } $tokenA
$gid = $group.id
Assert-True ($group.members.Count -eq 2) "A 创建群聊并拉入 B（2 名成员）"
$groupsB = @(Invoke-Api GET "/api/groups" $null $tokenB)
Assert-True (@($groupsB.id) -contains $gid) "B 的群聊列表包含新群"

# ---------- 5. WebSocket 实时私聊 ----------
Write-Host "`n[5] WebSocket 实时私聊"
$wsA = Connect-Ws $tokenA
$wsB = Connect-Ws $tokenB
Start-Sleep -Milliseconds 300
$null = Receive-Ws $wsA 300
$null = Receive-Ws $wsB 300

Send-Ws $wsA @{ action = "private"; to = $idB; content = "你好 B，这是私聊消息"; tempId = "t1" }
$mA = Receive-Ws $wsA 1500
$mB = Receive-Ws $wsB 1500
$ackA = $mA | Where-Object { $_.type -eq "ack" -and $_.tempId -eq "t1" }
$pushB = $mB | Where-Object { $_.type -eq "message" -and $_.message.type -eq "PRIVATE" }
Assert-True ($null -ne $ackA -and $ackA.message.content -eq "你好 B，这是私聊消息") "A 收到私聊发送回执 ack"
Assert-True ($null -ne $pushB -and $pushB.message.senderId -eq $idA -and $pushB.message.content -eq "你好 B，这是私聊消息") "B 实时收到 A 的私聊消息"

# ---------- 6. WebSocket 群聊 ----------
Write-Host "`n[6] WebSocket 群聊"
Send-Ws $wsB @{ action = "group"; groupId = $gid; content = "大家好，我是鲍勃"; tempId = "g1" }
$gB = Receive-Ws $wsB 1500
$gA = Receive-Ws $wsA 1500
$ackB = $gB | Where-Object { $_.type -eq "ack" -and $_.tempId -eq "g1" }
$pushA = $gA | Where-Object { $_.type -eq "message" -and $_.message.type -eq "GROUP" }
Assert-True ($null -ne $ackB -and $ackB.message.targetId -eq $gid) "B 收到群聊发送回执 ack"
Assert-True ($null -ne $pushA -and $pushA.message.content -eq "大家好，我是鲍勃") "A 实时收到群消息"

# ---------- 7. 权限校验 ----------
Write-Host "`n[7] WebSocket 权限校验（陌生人私聊 / 非成员拉取群历史）"
$regC = Invoke-Api POST "/api/auth/register" @{ username = $userC; nickname = "卡罗尔"; password = "123456" }
$wsC = Connect-Ws $regC.token
Start-Sleep -Milliseconds 300
$null = Receive-Ws $wsC 300
Send-Ws $wsC @{ action = "private"; to = $idA; content = "陌生人消息"; tempId = "c1" }
$mC = Receive-Ws $wsC 1500
$errC = $mC | Where-Object { $_.type -eq "error" -and $_.tempId -eq "c1" }
Assert-True ($null -ne $errC) "非好友私聊被服务端拒绝并返回 error"

$histDenied = $false
try { $null = Invoke-Api GET "/api/messages?type=GROUP&targetId=$gid" $null $regC.token } catch { $histDenied = ([int]$_.Exception.Response.StatusCode -eq 403) }
Assert-True $histDenied "非群成员拉取群历史被拒绝（403）"
$wsC.Abort()
$wsC.Dispose()

# ---------- 8. 历史消息 & 在线列表 ----------
Write-Host "`n[8] 历史消息 & 在线列表"
$histP = @(Invoke-Api GET "/api/messages?type=PRIVATE&targetId=$idB" $null $tokenA)
Assert-True (@($histP | Where-Object { $_.content -eq "你好 B，这是私聊消息" }).Count -eq 1) "私聊历史消息已持久化"
$histG = @(Invoke-Api GET "/api/messages?type=GROUP&targetId=$gid" $null $tokenA)
Assert-True (@($histG | Where-Object { $_.content -eq "大家好，我是鲍勃" }).Count -eq 1) "群聊历史消息已持久化"

$online = @(Invoke-Api GET "/api/users/online" $null $tokenA)
$onlineIds = @($online | ForEach-Object { $_.id })
Assert-True ($onlineIds -contains $idA -and $onlineIds -contains $idB) "在线列表包含 A 和 B"

# ---------- 9. 离线状态广播 ----------
Write-Host "`n[9] 离线状态广播"
$wsB.Abort()
$wsB.Dispose()
Start-Sleep -Milliseconds 500
$presence = Receive-Ws $wsA 1200 | Where-Object { $_.type -eq "presence" } | Select-Object -Last 1
Assert-True ($null -ne $presence -and (@($presence.online) -notcontains $idB)) "B 断开后 A 收到在线列表更新（不再包含 B）"

$wsA.Abort()
$wsA.Dispose()

# ---------- 总结 ----------
Write-Host "`n================ 测试结果 ================" -ForegroundColor Cyan
Write-Host "通过: $script:passed  失败: $script:failed"
if ($script:failed -gt 0) { exit 1 }
exit 0