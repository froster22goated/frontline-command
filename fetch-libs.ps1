# Downloads the compile-time mod jars into .\libs (they are not bundled with Frontline).
# Run from the project folder:  powershell -ExecutionPolicy Bypass -File .\fetch-libs.ps1
$ErrorActionPreference = "Stop"
New-Item -ItemType Directory -Force -Path "libs" | Out-Null
$jars = @(
  "https://cdn.modrinth.com/data/OypNE65K/versions/62q6mB5Q/tacz-neoforge-1.21.1-1.1.8-hotfix-r7.jar",
  "https://cdn.modrinth.com/data/Cd3DYqzn/versions/izD7dnxq/superbwarfare-0.8.9.2-hotfix-mc1.21.1-e0c2b27f.jar",
  "https://cdn.modrinth.com/data/N4vy2cag/versions/7pJnGOUF/fracturepoint-1.21.1-3.0.0-PT1-fix.jar",
  "https://cdn.modrinth.com/data/og4KPYmA/versions/7jPye7PA/pointblank-neoforge-1.21-2.2.0.jar",
  "https://cdn.modrinth.com/data/PMOR9v1z/versions/k5ZIe6El/ragdollified-1.21.1-1.1.1-RELEASE.jar",
  "https://cdn.modrinth.com/data/JIEwmDVI/versions/f3SxKzof/PresenceFootsteps-1.21.1-1.12.0-beta.1-1.21NeoForge.jar",
  "https://cdn.modrinth.com/data/vvuO3ImH/versions/8lywiRts/curios-neoforge-9.6.1%2B1.21.1.jar",
  "https://cdn.modrinth.com/data/8BmcQJ2H/versions/k7D9pAsm/geckolib-neoforge-1.21.1-4.9.6.jar",
  "https://cdn.modrinth.com/data/gedNE4y2/versions/HJZB6bmA/player-animation-lib-forge-2.0.4%2B1.21.1.jar"
)
foreach ($u in $jars) {
  $name = [System.Uri]::UnescapeDataString(($u -split "/")[-1])
  $out = Join-Path "libs" $name
  if (Test-Path $out) { Write-Host "have $name"; continue }
  Write-Host "get  $name"
  Invoke-WebRequest -Uri $u -OutFile $out -UseBasicParsing
}
Write-Host "Done. Build with:  .\gradlew.bat build   (jar: build\libs\)"
