param(
    [int]$Iterations = 20,
    [int]$DelayMs = 1000,
    [int]$CancelEvery = 5,
    [int]$RejectEvery = 7,
    [string]$OrderBaseUrl = "http://localhost:8080",
    [string]$InventoryBaseUrl = "http://localhost:8081",
    [string]$Username = "user",
    [string]$Password = "password"
)

$ErrorActionPreference = "Stop"

if ($CancelEvery -le 0 -or $RejectEvery -le 0) {
    throw "CancelEvery y RejectEvery deben ser mayores que cero."
}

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

Wait-Service -Uri $OrderBaseUrl -Name "order-service"
Wait-Service -Uri $InventoryBaseUrl -Name "inventory-service"

$stocks = Invoke-Api -Method Get -Uri "$InventoryBaseUrl/inventory/stocks"
if (-not ($stocks | Where-Object { $_.productId -eq "P1" })) {
    Invoke-Api -Method Post -Uri "$InventoryBaseUrl/inventory/stocks" -Body @{
        productId      = "P1"
        initialQuantity = 1000
    } | Out-Null
    Write-Host "Stock inicial creado para P1"
}

$submitted = 0
$cancelled = 0
$rejected = 0
$failed = 0

for ($i = 1; $i -le $Iterations; $i++) {
    try {
        $draft = Invoke-Api -Method Post -Uri "$OrderBaseUrl/orders/drafts" -Body @{
            customerEmail = "load-$i@example.com"
        }

        $isRejection = ($i % $RejectEvery -eq 0)
        $productId = if ($isRejection) { "UNKNOWN-SKU" } else { "P1" }
        $quantity = if ($isRejection) { 1 } else { Get-Random -Minimum 1 -Maximum 4 }

        Invoke-Api -Method Put -Uri "$OrderBaseUrl/orders/$($draft.id)" -Body @{
            lines = @(@{
                productId = $productId
                quantity  = $quantity
            })
        } | Out-Null

        $order = Invoke-Api -Method Post -Uri "$OrderBaseUrl/orders/$($draft.id)/submit"
        $submitted++
        Write-Host ("[{0}/{1}] order={2} status={3} product={4} qty={5}" -f `
            $i, $Iterations, $draft.id, $order.status, $productId, $quantity)

        if ($isRejection) {
            $rejected++
        } elseif ($i % $CancelEvery -eq 0) {
            Start-Sleep -Milliseconds 500
            try {
                $cancelledOrder = Invoke-Api -Method Post -Uri "$OrderBaseUrl/orders/$($draft.id)/cancel"
                $cancelled++
                Write-Host ("         cancel requested: order={0} status={1}" -f `
                    $draft.id, $cancelledOrder.status)
            } catch {
                $failed++
                Write-Host ("         cancel failed: order={0} {1}" -f $draft.id, $_.Exception.Message)
            }
        }
    } catch {
        $failed++
        Write-Host ("[{0}/{1}] request failed: {2}" -f $i, $Iterations, $_.Exception.Message)
    }

    Start-Sleep -Milliseconds $DelayMs
}

Write-Host ""
Write-Host ("Resumen: enviados={0} cancelaciones={1} rechazos_esperados={2} fallos={3}" -f `
    $submitted, $cancelled, $rejected, $failed)