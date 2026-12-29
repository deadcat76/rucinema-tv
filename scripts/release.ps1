#requires -Version 7.0
[CmdletBinding(DefaultParameterSetName='Prepare')]
param(
    [Parameter(ParameterSetName='Metadata')][switch]$MetadataOnly,
    [Parameter(ParameterSetName='Publish',Mandatory)][switch]$Publish,
    [Parameter(ParameterSetName='Publish',Mandatory)][ValidatePattern('^\d+\.\d+\.\d+$')][string]$Version
)
$ErrorActionPreference = 'Stop'
function Invoke-VerifiedCommand($Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed ($LASTEXITCODE)" }
}
Push-Location "$PSScriptRoot/.."
try {
    $repo = 'deadcat76/rucinema-tv'
    $gradle = Get-Content app/build.gradle.kts -Raw
    if ($gradle -notmatch '(?m)^\s*versionName\s*=\s*"(\d+\.\d+\.\d+)"') { throw 'Missing versionName' }
    $name = $Matches[1]
    if ($gradle -notmatch '(?m)^\s*versionCode\s*=\s*(\d+)\s*$') { throw 'Missing versionCode' }
    $code = $Matches[1]
    $tag = "v$name"
    if ($env:GITHUB_REF_TYPE -eq 'tag' -and $env:GITHUB_REF_NAME -ne $tag) { throw 'Wrong tag' }
    $sections = (Get-Content CHANGELOG.md -Raw) -split '(?m)^## '
    $notes = @($sections | Where-Object { $_.StartsWith("$name" + [char]10) -or $_.StartsWith("$name" + [char]13) })
    if ($notes.Count -ne 1) { throw "Expected one CHANGELOG entry for $name" }
    $body = $notes[0].Substring($name.Length).Trim()
    if (!$body) { throw 'Empty release notes' }
    Write-Host "$tag ($code)"
    if ($MetadataOnly) { return }
    $head = Invoke-VerifiedCommand git @('rev-parse','HEAD')
    if ($Publish) {
        if ($Version -ne $name) { throw 'Unexpected version' }
        if (Invoke-VerifiedCommand git @('status','--porcelain')) { throw 'Dirty checkout' }
        $remote = Invoke-VerifiedCommand git @('ls-remote',"https://github.com/$repo.git",'refs/heads/main',"refs/tags/$tag")
        if (@($remote).Count -ne 1 -or $remote -ne "$head$([char]9)refs/heads/main") { throw 'Expected current main and unused tag' }
    }
    $sdk = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
    $wrapper = if ($IsWindows) { '.\gradlew.bat' } else { './gradlew' }
    Invoke-VerifiedCommand $wrapper @('--no-daemon','clean','testDebugUnitTest','lintDebug','assembleRelease')
    $apk = 'app/build/outputs/apk/release/app-release.apk'
    $cert = Invoke-VerifiedCommand "$sdk/apksigner$(if ($IsWindows) {'.bat'})" @('verify','--print-certs',$apk)
    $pin = '92bb8481469106e63b0064fa056657410d51b120b1ba75ffdf4d3f6438b9c8e5'
    $signers = @($cert | Where-Object { $_ -match '^Signer #\d+ certificate SHA-256 digest:' })
    if ($signers.Count -ne 1 -or $signers[0] -ne "Signer #1 certificate SHA-256 digest: $pin") { throw 'Unexpected signing certificate' }
    $info = Invoke-VerifiedCommand "$sdk/aapt$(if ($IsWindows) {'.exe'})" @('dump','badging',$apk)
    if (!$info[0].StartsWith("package: name='com.dlna.rucinema' versionCode='$code' versionName='$name' ")) { throw 'Unexpected APK metadata' }
    $dir = 'build/distribution'
    New-Item $dir -ItemType Directory -Force | Out-Null
    $file = "RuCinema-TV-$name.apk"
    Copy-Item $apk "$dir/$file"
    $hash = (Get-FileHash "$dir/$file").Hash.ToLowerInvariant()
    "$hash  $file" | Set-Content "$dir/$file.sha256" -Encoding ascii
    "$body$([char]10)$([char]10)APK подписан тем же отладочным сертификатом, что и 1.2.0.$([char]10)$([char]10)SHA-256 $hash" | Set-Content "$dir/notes.md" -Encoding utf8
    Write-Host "$dir/$file $hash"
    if (!$Publish) { return }
    if ((Invoke-VerifiedCommand git @('rev-parse','HEAD')) -ne $head -or (Invoke-VerifiedCommand git @('status','--porcelain'))) { throw 'Checkout changed' }
    Invoke-VerifiedCommand gh @('release','create',$tag,'-R',$repo,'--draft','--target',$head,'--title',"RuCinema TV $tag",'--notes-file',"$dir/notes.md","$dir/$file","$dir/$file.sha256")
    $draft = Invoke-VerifiedCommand gh @('release','view',$tag,'-R',$repo,'--json','assets,isDraft,targetCommitish') | ConvertFrom-Json
    $asset = @($draft.assets | Where-Object name -eq $file)
    if (!$draft.isDraft -or $draft.targetCommitish -ne $head -or $asset.Count -ne 1 -or $asset[0].digest -ne "sha256:$hash") { throw 'Inspect draft before proceeding' }
    Invoke-VerifiedCommand gh @('release','edit',$tag,'-R',$repo,'--draft=false','--latest')
} finally { Pop-Location }
