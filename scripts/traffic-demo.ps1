param(
    [string]$OrderBaseUrl = "http://localhost:8080",
    [string]$InventoryBaseUrl = "http://localhost:8081",
    [string]$ProductId = "P1",
    [switch]$Once
)

$ErrorActionPreference = "Stop"
$traffic = Join-Path $PSScriptRoot "traffic.ps1"

$phases = @(
    @{
        Name = "Calma"
        Args = @{
            Iterations = 20; MinDelayMs = 700; MaxDelayMs = 1500
            BurstProbability = 0.02; CancelProbability = 0.05
            RejectProbability = 0.0; DrainProbability = 0.0
            StockLowWatermark = 20; StockHighWatermark = 100
            RestockMin = 20; RestockMax = 40
        }
    },
    @{
        Name = "Pico de tráfico"
        Args = @{
            Iterations = 30; MinDelayMs = 50; MaxDelayMs = 250
            BurstProbability = 0.50; CancelProbability = 0.15
            RejectProbability = 0.05; DrainProbability = 0.05
            StockLowWatermark = 20; StockHighWatermark = 100
            RestockMin = 20; RestockMax = 40
        }
    },
    @{
        Name = "Sin stock"
        Args = @{
            Iterations = 20; MinDelayMs = 100; MaxDelayMs = 300
            BurstProbability = 0.10; CancelProbability = 0.05
            RejectProbability = 0.0; DrainProbability = 0.90
            StockLowWatermark = 0; StockHighWatermark = 100
            RestockMin = 0; RestockMax = 0
        }
    },
    @{
        Name = "Recuperación de stock"
        Args = @{
            Iterations = 20; MinDelayMs = 400; MaxDelayMs = 900
            BurstProbability = 0.05; CancelProbability = 0.05
            RejectProbability = 0.0; DrainProbability = 0.0
            StockLowWatermark = 20; StockHighWatermark = 100
            RestockMin = 40; RestockMax = 80
        }
    },
    @{
        Name = "Errores de negocio"
        Args = @{
            Iterations = 20; MinDelayMs = 200; MaxDelayMs = 500
            BurstProbability = 0.10; CancelProbability = 0.10
            RejectProbability = 0.40; DrainProbability = 0.10
            StockLowWatermark = 20; StockHighWatermark = 100
            RestockMin = 20; RestockMax = 40
        }
    }
)

try {
    while ($true) {
        foreach ($phase in $phases) {
            Write-Host ""
            Write-Host "========================================" -ForegroundColor Cyan
            Write-Host " FASE: $($phase.Name)" -ForegroundColor Cyan
            Write-Host "========================================" -ForegroundColor Cyan
            Write-Host ""

            $phaseArgs = $phase.Args.Clone()
            $phaseArgs.OrderBaseUrl = $OrderBaseUrl
            $phaseArgs.InventoryBaseUrl = $InventoryBaseUrl
            $phaseArgs.ProductId = $ProductId

            & $traffic @phaseArgs
            Start-Sleep -Seconds 2
        }

        if ($Once) {
            break
        }
    }
} finally {
    Write-Host ""
    Write-Host "Generador de tráfico detenido." -ForegroundColor Yellow
}
