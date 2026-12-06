$ErrorActionPreference = "Stop"

$baseDir = "C:\work\guardian-panic"
$bt = "$baseDir\apk-tools\build-tools\android-14"
$jdk = "$baseDir\apk-tools\jdk\jdk-17.0.20.1+1"
$env:JAVA_HOME = $jdk
$env:PATH = "$jdk\bin;$bt;$env:PATH"
$androidJar = "$baseDir\apk-tools\platform\android-34\android.jar"
$srcDir = "$baseDir\android-src"
$buildDir = "$baseDir\android-build"
$assetsDir = "$srcDir\assets"

Write-Host "Creating build directories..."
if (!(Test-Path "$buildDir")) { New-Item -ItemType Directory -Path "$buildDir" -Force | Out-Null }
if (!(Test-Path "$buildDir\compiled_res")) { New-Item -ItemType Directory -Path "$buildDir\compiled_res" -Force | Out-Null }
if (!(Test-Path "$buildDir\gen")) { New-Item -ItemType Directory -Path "$buildDir\gen" -Force | Out-Null }
if (!(Test-Path "$buildDir\classes")) { New-Item -ItemType Directory -Path "$buildDir\classes" -Force | Out-Null }
if (!(Test-Path "$buildDir\dex")) { New-Item -ItemType Directory -Path "$buildDir\dex" -Force | Out-Null }

# Ensure icon
$pngPath = Join-Path $env:LOCALAPPDATA "GuardianPanic\alliance-shield.png"
if (Test-Path $pngPath) {
    Copy-Item $pngPath "$srcDir\res\drawable\ic_launcher.png" -Force
}

Write-Host "1. Compiling Android resources with aapt2..."
& "$bt\aapt2.exe" compile --dir "$srcDir\res" -o "$buildDir\compiled_res\res.zip"

Write-Host "2. Linking resources with aapt2 (clean base APK)..."
if (Test-Path "$buildDir\unsigned.apk") { Remove-Item "$buildDir\unsigned.apk" -Force }
& "$bt\aapt2.exe" link -o "$buildDir\unsigned.apk" -I "$androidJar" --manifest "$srcDir\AndroidManifest.xml" --java "$buildDir\gen" "$buildDir\compiled_res\res.zip" --auto-add-overlay

Write-Host "3. Adding assets into APK with pure Unix forward slashes (/)..."
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$zip = [System.IO.Compression.ZipFile]::Open("$buildDir\unsigned.apk", [System.IO.Compression.ZipArchiveMode]::Update)
$allAssetFiles = Get-ChildItem -Path "$assetsDir" -Recurse -File
$count = 0
foreach ($f in $allAssetFiles) {
    $rel = $f.FullName.Substring($assetsDir.Length).TrimStart('\', '/')
    $entryName = "assets/" + $rel.Replace('\', '/')
    
    $existing = $zip.GetEntry($entryName)
    if ($existing) { $existing.Delete() }
    
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $f.FullName, $entryName, [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    $count++
}
$zip.Dispose()
Write-Host "   Added $count asset files with forward slashes."

Write-Host "4. Compiling Java sources with javac..."
$javaFiles = Get-ChildItem -Path "$srcDir\src", "$buildDir\gen" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
& "$jdk\bin\javac.exe" -encoding UTF-8 -source 1.8 -target 1.8 -bootclasspath "$androidJar" -classpath "$androidJar" -d "$buildDir\classes" $javaFiles

Write-Host "5. Converting bytecode to DEX with d8..."
$classFiles = Get-ChildItem -Path "$buildDir\classes" -Recurse -Filter "*.class" | ForEach-Object { $_.FullName }
& "$bt\d8.bat" --lib "$androidJar" --output "$buildDir\dex" $classFiles

Write-Host "6. Adding classes.dex into APK..."
& "$jdk\bin\jar.exe" uf "$buildDir\unsigned.apk" -C "$buildDir\dex" classes.dex

Write-Host "7. Aligning APK with zipalign..."
if (Test-Path "$buildDir\aligned.apk") { Remove-Item "$buildDir\aligned.apk" -Force }
& "$bt\zipalign.exe" -f -p 4 "$buildDir\unsigned.apk" "$buildDir\aligned.apk"

Write-Host "8. Signing APK with apksigner..."
$ks = "$buildDir\release.keystore"
if (!(Test-Path $ks)) {
    & "$jdk\bin\keytool.exe" -genkeypair -v -keystore "$ks" -alias alliance -keyalg RSA -keysize 2048 -validity 10000 -storepass alliance123 -keypass alliance123 -dname "CN=AllianceShield, OU=Guardian, O=Alliance, L=City, S=State, C=US"
}

$localAppApk = Join-Path $env:LOCALAPPDATA "GuardianPanic\AllianceShield.apk"
& "$bt\apksigner.bat" sign --min-sdk-version 21 --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --ks "$ks" --ks-pass pass:alliance123 --key-pass pass:alliance123 --out "$localAppApk" "$buildDir\aligned.apk"
& "$bt\apksigner.bat" verify -v "$localAppApk"
Copy-Item "$localAppApk" "$baseDir\AllianceShield.apk" -Force

$desktopApk = [System.IO.Path]::Combine([System.Environment]::GetFolderPath([System.Environment+SpecialFolder]::Desktop), "AllianceShield.apk")
Copy-Item "$localAppApk" "$desktopApk" -Force

$downloadsApk = "C:\Users\Lenovo\Downloads\AllianceShield.apk"
if (Test-Path "C:\Users\Lenovo\Downloads") {
    Copy-Item "$localAppApk" "$downloadsApk" -Force
}

$apkSize = (Get-Item "$localAppApk").Length
Write-Host "SUCCESS! Signed APK created at: $localAppApk ($apkSize bytes)"
Write-Host "Desktop Copy: $desktopApk"
