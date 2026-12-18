param(
    [long]$OrderId,
    [string]$TraceId,
    [string]$EventType = "OrderCreated",
    [string]$TempoUrl = "http://localhost:3200",
    [string]$DatabaseContainer = "workshop-postgres",
    [string]$DatabaseName = "workshop",
    [string]$DatabaseUser = "workshop",
    [string]$OutFile = "trace.html",
    [switch]$Latest,
    [switch]$Watch,
    [int]$IntervalSeconds = 5,
    [switch]$Open
)

$ErrorActionPreference = "Stop"

function Get-TraceIdFromOrder {
    param([long]$Id, [string]$Type)

    $sql = "SELECT traceparent FROM outbox WHERE order_id = $Id"
    if ($Type) {
        $sql += " AND event_type = '$Type'"
    }
    $sql += " ORDER BY id DESC LIMIT 1;"

    $traceparent = (docker exec $DatabaseContainer psql -U $DatabaseUser -d $DatabaseName -t -A -c $sql | Out-String).Trim()
    if (-not $traceparent) {
        throw "No hay traceparent para order_id=$Id event_type=$Type"
    }
    return ($traceparent.Split("-"))[1]
}

function Get-LatestOrderId {
    $sql = "SELECT order_id FROM outbox WHERE traceparent IS NOT NULL ORDER BY id DESC LIMIT 1;"
    $value = (docker exec $DatabaseContainer psql -U $DatabaseUser -d $DatabaseName -t -A -c $sql | Out-String).Trim()
    if (-not $value) { throw "No hay órdenes con traceparent en el outbox." }
    return [long]$value
}

function Get-SpanService {
    param($Batch)
    $attr = $Batch.resource.attributes | Where-Object { $_.key -eq "service.name" } | Select-Object -First 1
    if ($attr -and $attr.value.stringValue) { return $attr.value.stringValue }
    return "unknown-service"
}

function Get-TraceHtml {
    param([string]$ResolvedTraceId, [long]$ResolvedOrderId, [bool]$AutoRefresh)

    $trace = Invoke-RestMethod -Uri "$TempoUrl/api/traces/$ResolvedTraceId" -TimeoutSec 10
    $spans = @()
    foreach ($batch in $trace.batches) {
        $service = Get-SpanService -Batch $batch
        foreach ($scopeSpan in $batch.scopeSpans) {
            foreach ($span in $scopeSpan.spans) {
                $spans += [pscustomobject]@{
                    Service      = $service
                    Name         = $span.name
                    SpanId       = $span.spanId
                    ParentSpanId = $span.parentSpanId
                    Start        = [double]$span.startTimeUnixNano
                    End          = [double]$span.endTimeUnixNano
                }
            }
        }
    }

    if ($spans.Count -eq 0) { throw "Tempo no devolvió spans para $ResolvedTraceId" }

    $minStart = ($spans | Measure-Object Start -Minimum).Minimum
    $maxEnd = ($spans | Measure-Object End -Maximum).Maximum
    $totalMs = ($maxEnd - $minStart) / 1000000

    $spanMap = @{}
    foreach ($span in $spans) { $spanMap[$span.SpanId] = $span }

    function Get-Depth {
        param($Span)
        $depth = 0
        $current = $Span
        while ($current.ParentSpanId -and $spanMap.ContainsKey($current.ParentSpanId)) {
            $depth++
            $current = $spanMap[$current.ParentSpanId]
            if ($depth -gt 50) { break }
        }
        return $depth
    }

    $rows = foreach ($span in ($spans | Sort-Object Start)) {
        $startMs = ($span.Start - $minStart) / 1000000
        $durationMs = ($span.End - $span.Start) / 1000000
        $left = if ($totalMs -gt 0) { [math]::Round(($startMs / $totalMs) * 100, 2) } else { 0 }
        $width = if ($totalMs -gt 0) { [math]::Max(0.5, [math]::Round(($durationMs / $totalMs) * 100, 2)) } else { 100 }
        $depth = Get-Depth -Span $span
        $serviceClass = $span.Service -replace "[^a-zA-Z0-9_-]", "_"
        $name = [System.Net.WebUtility]::HtmlEncode($span.Name)
        @"
        <div class="row">
          <div class="label" style="padding-left:$($depth * 18)px">
            <span class="badge $serviceClass">$($span.Service)</span> $name
          </div>
          <div class="timeline">
            <div class="bar $serviceClass" style="margin-left:$left%;width:$width%"></div>
          </div>
          <div class="duration">$([math]::Round($durationMs, 2)) ms</div>
        </div>
"@
    }

    $refresh = if ($AutoRefresh) { "<meta http-equiv='refresh' content='$IntervalSeconds'>" } else { "" }
    $orderLabel = if ($ResolvedOrderId) { "Order #$ResolvedOrderId" } else { "Order" }
    $timestamp = (Get-Date).ToString("yyyy-MM-dd HH:mm:ss")

    return @"
<!doctype html>
<html lang="es">
<head>
  <meta charset="utf-8">
  $refresh
  <title>Order Journey - $ResolvedTraceId</title>
  <style>
    body { font-family: Segoe UI, Arial, sans-serif; background:#0f172a; color:#e2e8f0; margin:0; padding:28px; }
    h1 { margin:0 0 6px; font-size:24px; }
    .meta { color:#94a3b8; font-size:13px; margin-bottom:24px; }
    .journey { display:flex; align-items:center; gap:12px; flex-wrap:wrap; margin:24px 0 30px; }
    .node { border:1px solid #334155; border-radius:12px; padding:14px 18px; background:#111c33; min-width:130px; text-align:center; }
    .node strong { display:block; font-size:15px; }
    .node span { color:#94a3b8; font-size:12px; }
    .arrow { color:#38bdf8; font-size:22px; }
    .panel { background:#111827; border:1px solid #1f2937; border-radius:14px; padding:18px; }
    .row { display:grid; grid-template-columns:minmax(260px, 36%) 1fr 90px; gap:12px; align-items:center; padding:6px 0; border-bottom:1px solid #1f2937; }
    .label { font-size:13px; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
    .timeline { background:#1e293b; border-radius:6px; height:14px; overflow:hidden; }
    .bar { height:14px; border-radius:6px; background:#38bdf8; }
    .duration { color:#94a3b8; font-size:12px; text-align:right; }
    .badge { display:inline-block; padding:2px 7px; border-radius:999px; font-size:10px; margin-right:6px; background:#334155; }
    .order-service { background:#2563eb; }
    .inventory-service { background:#059669; }
    .kafka { background:#b45309; }
    .legend { color:#94a3b8; font-size:12px; margin-top:16px; }
    .legend span { margin-right:16px; }
  </style>
</head>
<body>
  <h1>Order Journey</h1>
  <div class="meta">
    $orderLabel · trace $ResolvedTraceId · $($spans.Count) spans · $([math]::Round($totalMs, 2)) ms · $timestamp
  </div>

  <div class="journey">
    <div class="node"><strong>Order</strong><span>recibe y persiste</span></div>
    <div class="arrow">→</div>
    <div class="node"><strong>Kafka</strong><span>orders.created</span></div>
    <div class="arrow">→</div>
    <div class="node"><strong>Inventory</strong><span>reserva stock</span></div>
    <div class="arrow">→</div>
    <div class="node"><strong>Kafka</strong><span>inventory.reserved</span></div>
    <div class="arrow">→</div>
    <div class="node"><strong>Order</strong><span>confirma</span></div>
  </div>

  <div class="panel">
$($rows -join "`n")
  </div>

  <div class="legend">
    <span>■ order-service</span>
    <span>■ inventory-service</span>
    <span>La barra representa el tiempo relativo dentro de la traza.</span>
  </div>
</body>
</html>
"@
}

$lastOrderId = $OrderId
try {
    while ($true) {
        if ($Latest) {
            $lastOrderId = Get-LatestOrderId
            $TraceId = $null
        }

        $resolvedTraceId = $TraceId
        if (-not $resolvedTraceId) {
            if (-not $lastOrderId) { throw "Indica -OrderId, -TraceId o -Latest." }
            $resolvedTraceId = Get-TraceIdFromOrder -Id $lastOrderId -Type $EventType
        }

        $html = Get-TraceHtml -ResolvedTraceId $resolvedTraceId -ResolvedOrderId $lastOrderId -AutoRefresh:$Watch
        $target = [IO.Path]::GetFullPath((Join-Path (Get-Location) $OutFile))
        [IO.File]::WriteAllText($target, $html, (New-Object System.Text.UTF8Encoding($false)))

        Write-Host "HTML generado: $target" -ForegroundColor Green
        Write-Host "Trace: $resolvedTraceId  Order: $lastOrderId" -ForegroundColor DarkGray

        if ($Open) { Start-Process $target }

        if (-not $Watch) { break }
        Start-Sleep -Seconds $IntervalSeconds
    }
} finally {
    if ($Watch) { Write-Host "Visor detenido." -ForegroundColor Yellow }
}
