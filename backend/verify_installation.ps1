$baseUrl = "http://localhost:8080/api"
$accessToken = $env:ACCESS_TOKEN

Write-Host "Checking Backend Health..."
$health = Invoke-RestMethod -Method Get -Uri "$baseUrl/health"
Write-Host "Health Check Passed: $($health.status)" -ForegroundColor Green

if ([string]::IsNullOrWhiteSpace($accessToken)) {
    Write-Host "Set ACCESS_TOKEN manually to verify protected APIs; no credential is embedded in this script." -ForegroundColor Yellow
    exit 0
}

$headers = @{ Authorization = "Bearer $accessToken" }
Write-Host "Checking authenticated user..."
$me = Invoke-RestMethod -Method Get -Uri "$baseUrl/auth/me" -Headers $headers
Write-Host "Authenticated user ID: $($me.id)" -ForegroundColor Green

Write-Host "Checking protected transaction and budget reads..."
$transactions = Invoke-RestMethod -Method Get -Uri "$baseUrl/transactions" -Headers $headers
$budgets = Invoke-RestMethod -Method Get -Uri "$baseUrl/budgets" -Headers $headers
Write-Host "Protected API checks passed. Transactions=$($transactions.Count), Budgets=$($budgets.Count)" -ForegroundColor Green
