param(
    [long]$OrderId,
    [string]$TraceId,
    [string]$EventType = "OrderCreated",
    [string]$TempoUrl = "http://localhost:3200",
    [string]$DatabaseContainer = "workshop-postgres",
    [string]$DatabaseName = "workshop",
    [string]$DatabaseUser = "workshop"
)

$ErrorActionPreference = "Stop"

function Get-TraceIdFromOrder {
    param([long]$Id, [string]$Type)

    $sql = "SELECT traceparent FROM outbox WHERE order_id = $Id"
    if ($Type) {
        $sql += " AND event_type = '$Type'"
    }
    $sql += " ORDER BY id DESC LIMIT 1;"

    $traceparent = docker exec $DatabaseContainer psql -U $DatabaseUser -d $DatabaseName -t -A -c $sql
    $traceparent = ($traceparent | Out-String).Trim()
    if (-not $traceparent) {
        throw "No hay traceparent para order_id=$Id event_type=$Type"
    }

    $parts = $traceparent.Split("-")
    if ($parts.Count -lt 4) {
        throw "traceparent inválido: $traceparent"
    }
    return $parts[1]
}

function Get-SpanService {
    param($Batch)
    $attr = $Batch.resource.attributes | Where-Object { $_.key -eq "service.name" } | Select-Object -First 1
    if ($attr -and $attr.value.stringValue) { return $attr.value.stringValue }
    return "unknown-service"
}

function Show-Span {
    param($Span, [int]$Depth)

    if ($script:Visited.ContainsKey($Span.SpanId)) {
        return
    }
    $script:Visited[$Span.SpanId] = $true

    $indent = "  " * $Depth
    $durationMs = [math]::Round(([double]$Span.End - [double]$Span.Start) / 1000000, 2)
    Write-Host ("{0}[{1}] {2} ({3} ms)" -f $indent, $Span.Service, $Span.Name, $durationMs)

    $children = $script:Spans |
        Where-Object { $_.ParentSpanId -eq $Span.SpanId } |
        Sort-Object Start
    foreach ($child in $children) {
        Show-Span -Span $child -Depth ($Depth + 1)
    }
}

if (-not $TraceId) {
    if (-not $OrderId) {
        throw "Indica -OrderId o -TraceId."
    }
    $TraceId = Get-TraceIdFromOrder -Id $OrderId -Type $EventType
}

Write-Host ""
Write-Host "TRACE $TraceId" -ForegroundColor Cyan
Write-Host ""

$trace = Invoke-RestMethod -Uri "$TempoUrl/api/traces/$TraceId" -TimeoutSec 10
$script:Spans = @()
foreach ($batch in $trace.batches) {
    $service = Get-SpanService -Batch $batch
    foreach ($scopeSpan in $batch.scopeSpans) {
        foreach ($span in $scopeSpan.spans) {
            $script:Spans += [pscustomobject]@{
                Service      = $service
                Name         = $span.name
                SpanId       = $span.spanId
                ParentSpanId = $span.parentSpanId
                Start        = $span.startTimeUnixNano
                End          = $span.endTimeUnixNano
            }
        }
    }
}

if ($script:Spans.Count -eq 0) {
    throw "Tempo no devolvió spans para la traza $TraceId"
}

$spanIds = @{}
foreach ($span in $script:Spans) { $spanIds[$span.SpanId] = $true }
foreach ($span in $script:Spans) {
    if ($span.ParentSpanId -and -not $spanIds.ContainsKey($span.ParentSpanId)) {
        $span.ParentSpanId = $null
    }
}

$script:Visited = @{}
$roots = $script:Spans | Where-Object { -not $_.ParentSpanId } | Sort-Object Start
foreach ($root in $roots) {
    Show-Span -Span $root -Depth 0
}

Write-Host ""
Write-Host "Spans: $($script:Spans.Count)" -ForegroundColor DarkGray
