param(
    [switch]$Traffic,
    [int]$TrafficIterations = 10,
    [switch]$Cancel,
    [int]$TimeoutSeconds = 30
)

$ErrorActionPreference = "Stop"
$repo = Split-Path -Parent $PSScriptRoot
Set-Location $repo

$orderPort = 18080
$inventoryPort = 18081
$orderUrl = "http://localhost:$orderPort"
$inventoryUrl = "http://localhost:$inventoryPort"
$productId = "DEMO-SKU"
$pair = [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes("user:password"))
$headers = @{ Authorization = "Basic $pair" }

function Wait-Url {
    param([string]$Url, [string]$Name)
    for ($i = 0; $i -lt 60; $i++) {
        try {
            Invoke-RestMethod -Uri "$Url/actuator/health" -Headers $headers -TimeoutSec 2 | Out-Null
            return
        } catch {
            Start-Sleep -Seconds 1
        }
    }
    throw "$Name no responde en $Url"
}

function Get-OrderStatus {
    param([long]$OrderId)
    Invoke-RestMethod -Uri "$orderUrl/orders/$OrderId" -Headers $headers
}

$orderForward = $null
$inventoryForward = $null
try {
    Write-Host "== Kubernetes ==" -ForegroundColor Cyan
    kubectl config use-context docker-desktop | Out-Null

    Write-Host "== Infraestructura ==" -ForegroundColor Cyan
    docker compose up -d postgres kafka tempo prometheus grafana

    Write-Host "== Imágenes ==" -ForegroundColor Cyan
    docker build -t workshop/order-service:0.0.2 modules/order-service
    docker build -t workshop/inventory-service:0.0.2 modules/inventory-service

    Write-Host "== Despliegue ==" -ForegroundColor Cyan
    kubectl apply -k k8s
    kubectl rollout status deployment/order-service -n workshop --timeout=120s
    kubectl rollout status deployment/inventory-service -n workshop --timeout=120s

    $orderForward = Start-Process kubectl `
        -ArgumentList "port-forward", "-n", "workshop", "svc/order-service", "${orderPort}:8080" `
        -PassThru -WindowStyle Hidden
    $inventoryForward = Start-Process kubectl `
        -ArgumentList "port-forward", "-n", "workshop", "svc/inventory-service", "${inventoryPort}:8081" `
        -PassThru -WindowStyle Hidden

    Wait-Url -Url $orderUrl -Name "order-service"
    Wait-Url -Url $inventoryUrl -Name "inventory-service"

    $stocks = Invoke-RestMethod -Uri "$inventoryUrl/inventory/stocks" -Headers $headers
    if (-not ($stocks | Where-Object { $_.productId -eq $productId })) {
        Invoke-RestMethod -Uri "$inventoryUrl/inventory/stocks" -Method Post -Headers $headers `
            -ContentType "application/json" `
            -Body (@{ productId = $productId; initialQuantity = 100 } | ConvertTo-Json) | Out-Null
        Write-Host "Stock inicial creado para $productId" -ForegroundColor DarkGray
    }

    Write-Host "== Ciclo del pedido ==" -ForegroundColor Cyan
    $draft = Invoke-RestMethod -Uri "$orderUrl/orders/drafts" -Method Post -Headers $headers `
        -ContentType "application/json" `
        -Body (@{ customerEmail = "demo@example.com" } | ConvertTo-Json)
    $orderId = $draft.id
    Write-Host "1. Draft creado: order=$orderId status=$($draft.status)" -ForegroundColor Green

    Invoke-RestMethod -Uri "$orderUrl/orders/$orderId" -Method Put -Headers $headers `
        -ContentType "application/json" `
        -Body (@{ lines = @(@{ productId = $productId; quantity = 1 }) } | ConvertTo-Json -Depth 6) | Out-Null
    Write-Host "2. Línea añadida: $productId x1" -ForegroundColor Green

    $submitted = Invoke-RestMethod -Uri "$orderUrl/orders/$orderId/submit" -Method Post -Headers $headers
    Write-Host "3. Submit: status=$($submitted.status)" -ForegroundColor Green

    if ($Cancel) {
        Start-Sleep -Seconds 1
        $cancelled = Invoke-RestMethod -Uri "$orderUrl/orders/$orderId/cancel" -Method Post -Headers $headers
        Write-Host "4. Cancelación solicitada: status=$($cancelled.status)" -ForegroundColor Yellow
    }

    $lastStatus = $null
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        $order = Get-OrderStatus -OrderId $orderId
        if ($order.status -ne $lastStatus) {
            Write-Host "   hito: $($order.status)" -ForegroundColor Magenta
            $lastStatus = $order.status
        }
        if ($order.status -in @("CONFIRMED", "CANCELLED", "REJECTED")) {
            break
        }
        Start-Sleep -Seconds 1
    }

    if ($Traffic) {
        Write-Host "== Tráfico simulado ==" -ForegroundColor Cyan
        & "$PSScriptRoot\traffic.ps1" `
            -Iterations $TrafficIterations `
            -OrderBaseUrl $orderUrl `
            -InventoryBaseUrl $inventoryUrl `
            -ProductId $productId `
            -StockLowWatermark 20 `
            -StockHighWatermark 100 `
            -RestockMin 20 `
            -RestockMax 50
    }

    Write-Host "== Fin ==" -ForegroundColor Cyan
    Write-Host "Grafana: http://localhost:3000  |  Prometheus: http://localhost:9090"
} finally {
    if ($orderForward) { Stop-Process -Id $orderForward.Id -Force -ErrorAction SilentlyContinue }
    if ($inventoryForward) { Stop-Process -Id $inventoryForward.Id -Force -ErrorAction SilentlyContinue }
}
