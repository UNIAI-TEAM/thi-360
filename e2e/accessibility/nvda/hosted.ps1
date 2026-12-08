$ErrorActionPreference = 'Stop'
if ($env:GITHUB_ACTIONS -ne 'true' -or $env:RUNNER_ENVIRONMENT -ne 'github-hosted' -or $env:RUNNER_OS -ne 'Windows') { throw 'Requires a dedicated GitHub-hosted Windows runner.' }
$dir = Join-Path $env:RUNNER_TEMP 'support-nvda'
$env:NVDA_CHECK_DIR=$dir
New-Item -ItemType Directory -Path $dir | Out-Null
$result = Join-Path $dir 'result.json'
$phase = 'desktop'
try {
    if ((Get-Process -Id $PID).SessionId -eq 0 -or -not [Environment]::UserInteractive) { throw 'No interactive desktop.' }
    if (Get-Process nvda,nvda_noUIAccess -ErrorAction SilentlyContinue) { throw 'Another reader is running.' }
    function Verify-NvdaBinary($path,$expected) {
        if ((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $expected) { throw 'Unexpected binary hash.' }
        $signature = Get-AuthenticodeSignature -LiteralPath $path
        if ($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Thumbprint -ne '4E9A772A99C1A3B713766DAC4B3545236CC2AE72' -or $signature.SignerCertificate.Subject -notmatch 'NV Access Limited') { throw 'Unexpected publisher or signature.' }
    }
    $phase='releaseVerification'
    $installer=Join-Path $dir 'nvda.exe'
    Invoke-WebRequest 'https://github.com/nvaccess/nvda/releases/download/release-2026.3.2/nvda_2026.3.2.exe' -OutFile $installer
    Verify-NvdaBinary $installer 'daf2abfe6f94ba4cb842d39f1a65224a6c6954ad1cb965332d554b70169bd13e'
    $extract=Join-Path $dir 'extracted'
    & 7z x $installer "-o$extract" -y | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Could not extract portable software.' }
    $binary=Join-Path $extract '$PLUGINSDIR/app/nvda_noUIAccess.exe'
    Verify-NvdaBinary $binary '23cadc236ad260d237c3ae3e6f2f3a58fc669f8bde6d9529a680a5a921037871'
    $phase='readerStart'
    $cfg=New-Item -Type Directory -Path (Join-Path $dir 'config')
    $log=Join-Path $dir 'speech.log'
    @('[general]','language = vi','showWelcomeDialogAtStartup = False','[update]','autoCheck = False','startupNotification = False','[speech]','synth = silence') | Set-Content ($cfg.FullName + '/nvda.ini') -Encoding utf8NoBOM
    $argsList='--minimal --no-sr-flag --disable-addons --config-path "'+$cfg.FullName+'" --log-file "'+$log+'" --log-level 12'
    $reader=Start-Process -FilePath $binary -ArgumentList $argsList -WindowStyle Hidden -PassThru
    $ready=$false
    for ($i=0; $i -lt 60; $i++) {
        Start-Sleep -Milliseconds 500
        if ((Test-Path $log) -and ((Get-Content -Raw -LiteralPath $log -ErrorAction SilentlyContinue) -match 'NVDA initialized')) { $ready=$true;break }
    }
    if (!$ready) { throw 'Reader initialization timed out.' }
    $phase='browser'
    node "$PSScriptRoot/probe.mjs"
    if ($LASTEXITCODE -ne 0) { throw 'Reader or product checks failed; see the scoped artifact.' }
} finally {
    if (!$result -or !(Test-Path $result)) { @{passed=$false;phase=$phase;commit=$env:GITHUB_SHA} | ConvertTo-Json | Set-Content $result }
    if ($reader -and !$reader.HasExited) { $reader.Kill(); $reader.WaitForExit(12000) | Out-Null }
}
