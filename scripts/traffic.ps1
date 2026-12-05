param(
    [int]$Iterations = 0,
    [int]$MinDelayMs = 200,
    [int]$MaxDelayMs = 2000,
    [double]$BurstProbability = 0.05,
    [double]$CancelProbability = 0.15,
    [double]$RejectProbability = 0.08,
    [double]$DrainProbability = 0.05,
    [int]$MinQuantity = 1,
    [int]$MaxQuantity = 5,
    [string]$ProductId = "P1",
    [int]$StockLowWatermark = 0,
    [int]$StockHighWatermark = 200,
    [int]$RestockMin = 30,
    [int]$RestockMax = 80,
    [string]$OrderBaseUrl = "http://localhost:8080",
    [string]$InventoryBaseUrl = "http://localhost:8081",
    [string]$Username = "user",
    [string]$Password = "password"
)

$ErrorActionPreference = "Stop"

if ($MaxDelayMs -lt $MinDelayMs) { throw "MaxDelayMs no puede ser menor que MinDelayMs." }
if ($MaxQuantity -lt $MinQuantity) { throw "MaxQuantity no puede ser menor que MinQuantity." }
if ($StockHighWatermark -le $StockLowWatermark) { throw "StockHighWatermark debe ser mayor que StockLowWatermark." }
if ($RestockMax -lt $RestockMin) { throw "RestockMax no puede ser menor que RestockMin." }
if ($CancelProbability -lt 0 -or $CancelProbability -gt 1) { throw "CancelProbability debe estar entre 0 y 1." }
if ($RejectProbability -lt 0 -or $RejectProbability -gt 1) { throw "RejectProbability debe estar entre 0 y 1." }
if ($DrainProbability -lt 0 -or $DrainProbability -gt 1) { throw "DrainProbability debe estar entre 0 y 1." }
if ($BurstProbability -lt 0 -or $BurstProbability -gt 1) { throw "BurstProbability debe estar entre 0 y 1." }

$pair = [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes("${Username}:${Password}"))
$headers = @{ Authorization = "Basic $pair" }

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Uri,
        $Body = $null
    )

    $params = @{
        Method      = $Method
        Uri         = $Uri
        Headers     = $headers
        ContentType = "application/json"
    }
    if ($null -ne $Body) {
        $params.Body = ($Body | ConvertTo-Json -Depth 6)
    }
    Invoke-RestMethod @params
}

function Wait-Service {
    param([string]$Uri, [string]$Name)

    try {
        Invoke-Api -Method Get -Uri "$Uri/actuator/health" | Out-Null
    } catch {
        throw "$Name no responde en $Uri. Arranca los servicios antes de ejecutar el script."
    }
}

function Get-Stock {
    $stocks = Invoke-Api -Method Get -Uri "$InventoryBaseUrl/inventory/stocks"
    $stock = $stocks | Where-Object { $_.productId -eq $ProductId } | Select-Object -First 1
    if ($null -eq $stock) {
        return $null
    }
    return [int]$stock.availableQuantity
}

function Add-Stock {
    param([int]$Quantity)
    if ($Quantity -le 0) { return }
    Invoke-Api -Method Post -Uri "$InventoryBaseUrl/inventory/stocks/$ProductId/movements" -Body @{
        movementType = "entrada"
        quantity     = $Quantity
    } | Out-Null
}

function Remove-Stock {
    param([int]$Quantity)
    if ($Quantity -le 0) { return }
    Invoke-Api -Method Post -Uri "$InventoryBaseUrl/inventory/stocks/$ProductId/movements" -Body @{
        movementType = "salida"
        quantity     = $Quantity
    } | Out-Null
}

Wait-Service -Uri $OrderBaseUrl -Name "order-service"
Wait-Service -Uri $InventoryBaseUrl -Name "inventory-service"

$stock = Get-Stock
if ($null -eq $stock) {
    Invoke-Api -Method Post -Uri "$InventoryBaseUrl/inventory/stocks" -Body @{
        productId       = $ProductId
        initialQuantity = $StockHighWatermark
    } | Out-Null
    Write-Host "Stock inicial creado para $ProductId con $StockHighWatermark unidades"
}

$submitted = 0
$cancelled = 0
$rejected = 0
$restocked = 0
$drained = 0
$failed = 0
$i = 0

if ($Iterations -eq 0) {
    Write-Host "Tráfico infinito hasta Ctrl+C. Pedidos: $ProductId."
} else {
    Write-Host "Ejecutando $Iterations iteraciones. Pedidos: $ProductId."
}

while ($Iterations -eq 0 -or $i -lt $Iterations) {
    $i++
    try {
        $stock = Get-Stock
        if ($stock -le $StockLowWatermark) {
            $room = $StockHighWatermark - $stock
            if ($room -gt 0) {
                $restock = Get-Random -Minimum $RestockMin -Maximum ($RestockMax + 1)
                $restock = [Math]::Min($restock, $room)
                Add-Stock -Quantity $restock
                $restocked++
                Write-Host ("         restock: +{0} (stock {1} -> {2})" -f $restock, $stock, ($stock + $restock))
            }
        }

        if ((Get-Random -Minimum 0.0 -Maximum 1.0) -lt $DrainProbability -and $stock -gt 0) {
            $drain = Get-Random -Minimum 1 -Maximum ([Math]::Min(10, $stock) + 1)
            Remove-Stock -Quantity $drain
            $drained++
            Write-Host ("         stock drain: -{0} (stock {1} -> {2})" -f $drain, $stock, ($stock - $drain))
        }

        $draft = Invoke-Api -Method Post -Uri "$OrderBaseUrl/orders/drafts" -Body @{
            customerEmail = "load-$i@example.com"
        }

        $isRejection = ((Get-Random -Minimum 0.0 -Maximum 1.0) -lt $RejectProbability)
        $product = if ($isRejection) { "UNKNOWN-SKU" } else { $ProductId }
        $quantity = Get-Random -Minimum $MinQuantity -Maximum ($MaxQuantity + 1)

        Invoke-Api -Method Put -Uri "$OrderBaseUrl/orders/$($draft.id)" -Body @{
            lines = @(@{
                productId = $product
                quantity  = $quantity
            })
        } | Out-Null

        $order = Invoke-Api -Method Post -Uri "$OrderBaseUrl/orders/$($draft.id)/submit"
        $submitted++
        Write-Host ("[{0}] order={1} status={2} product={3} qty={4}" -f $i, $draft.id, $order.status, $product, $quantity)

        if ($isRejection) {
            $rejected++
        } elseif ((Get-Random -Minimum 0.0 -Maximum 1.0) -lt $CancelProbability) {
            Start-Sleep -Milliseconds 300
            try {
                $cancelledOrder = Invoke-Api -Method Post -Uri "$OrderBaseUrl/orders/$($draft.id)/cancel"
                $cancelled++
                Write-Host ("         cancel requested: order={0} status={1}" -f $draft.id, $cancelledOrder.status)
            } catch {
                $failed++
                Write-Host ("         cancel failed: order={0} {1}" -f $draft.id, $_.Exception.Message)
            }
        }
    } catch {
        $failed++
        Write-Host ("[{0}] request failed: {1}" -f $i, $_.Exception.Message)
    }

    if ((Get-Random -Minimum 0.0 -Maximum 1.0) -lt $BurstProbability) {
        Start-Sleep -Milliseconds $MinDelayMs
    } else {
        Start-Sleep -Milliseconds (Get-Random -Minimum $MinDelayMs -Maximum ($MaxDelayMs + 1))
    }
}

Write-Host ""
Write-Host ("Resumen: enviados={0} cancelaciones={1} rechazos={2} reposiciones={3} salidas_stock={4} fallos={5}" -f `
    $submitted, $cancelled, $rejected, $restocked, $drained, $failed)