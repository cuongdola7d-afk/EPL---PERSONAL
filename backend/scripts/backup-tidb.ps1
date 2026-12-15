param(
    [Parameter(Mandatory = $true)]
    [string]$Label,
    [string]$SecretsFile = "D:\File Jva\PrismaXI-secrets\secrets\tidb-production.env",
    [string]$OutputDir = "D:\File Jva\PrismaXI-secrets\backups\tidb",
    [string]$CaFile = ""
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$pyScript = Join-Path $scriptDir "backup-tidb.py"

$python = Get-Command python -ErrorAction SilentlyContinue
if (-not $python) {
    Write-Output "BACKUP_FAILED python not found in PATH"
    exit 1
}

$argsList = @($pyScript, "--label", $Label, "--secrets-file", $SecretsFile, "--output-dir", $OutputDir)
if ($CaFile -and $CaFile.Trim().Length -gt 0) {
    $argsList += @("--ca-file", $CaFile)
}

& $python.Source @argsList
exit $LASTEXITCODE
