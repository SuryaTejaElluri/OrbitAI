# OrbitAI - Android toolchain setup (Windows). Everything goes on D: by default.
# Installs: Android Studio, Android SDK (command-line tools, platform-tools, latest platform,
# build-tools, emulator, one x86_64 system image) and creates an emulator called "Orbit_Phone".
# Running it means you accept the Android SDK License Agreement: https://developer.android.com/studio/terms
# Safe to re-run: finished steps are skipped.

param(
    [string]$Root = "D:\Android"
)

# "Continue": the SDK tools print warnings on stderr, which Windows PowerShell would otherwise
# turn into fatal errors. Real failures are checked explicitly and stop the script with throw.
$ErrorActionPreference = "Continue"
$ProgressPreference = "SilentlyContinue"   # makes downloads much faster in Windows PowerShell

$StudioDir = Join-Path $Root "Android Studio"
$Sdk       = Join-Path $Root "Sdk"
$GradleDir = Join-Path $Root ".gradle"
$AvdDir    = Join-Path $Root "avd"
$Log       = Join-Path $Root "setup.log"

function Step($text) { Write-Host ""; Write-Host "==> $text" -ForegroundColor Cyan; Add-Content -Path $Log -Value "$(Get-Date -Format s) $text" }
function Done($text) { Write-Host "    OK: $text" -ForegroundColor Green; Add-Content -Path $Log -Value "    OK: $text" }

New-Item -ItemType Directory -Force -Path $Root, $Sdk, $GradleDir, $AvdDir | Out-Null

# 1. Android Studio -----------------------------------------------------------------------
Step "Android Studio -> $StudioDir"
$DefaultStudio = "C:\Program Files\Android\Android Studio"
if (Test-Path (Join-Path $StudioDir "bin\studio64.exe")) {
    Done "already installed"
} else {
    # winget ignores --location for this package, so remove a copy on C: first (the two
    # installs would share one uninstall entry and Start-menu shortcut).
    if (($StudioDir -ne $DefaultStudio) -and (Test-Path (Join-Path $DefaultStudio "uninstall.exe"))) {
        Write-Host "    Removing the copy in $DefaultStudio (admin prompt: click Yes)."
        Start-Process -FilePath (Join-Path $DefaultStudio "uninstall.exe") `
            -ArgumentList "/S", "_?=$DefaultStudio" -Verb RunAs -Wait
        if (Test-Path (Join-Path $DefaultStudio "bin\studio64.exe")) { throw "Could not remove the copy on C:." }
        Start-Process -FilePath "cmd.exe" -ArgumentList "/c", "rmdir", "/s", "/q", "`"$DefaultStudio`"" -Verb RunAs -Wait
        Done "removed from C:"
    }

    # The installer always targets C:, so use Google's portable ZIP build instead.
    # URL and SHA-256 are read from https://developer.android.com/studio.
    $page = (Invoke-WebRequest -UseBasicParsing "https://developer.android.com/studio").Content
    $zipUrl = [regex]::Match($page, "https://[^`"'\s]+/android-studio-[a-z0-9\-]+-windows\.zip").Value
    if (-not $zipUrl) { throw "Could not find the Android Studio ZIP on developer.android.com/studio." }
    $zipName = Split-Path $zipUrl -Leaf
    $after = $page.Substring($page.IndexOf($zipName + "<"))
    $sha256 = [regex]::Match($after, "[0-9a-f]{64}").Value
    if (-not $sha256) { throw "Could not find the published SHA-256 for $zipName." }

    $zip = Join-Path $Root $zipName
    Write-Host "    Downloading $zipUrl (about 1.4 GB)"
    Invoke-WebRequest -UseBasicParsing $zipUrl -OutFile $zip
    if ((Get-FileHash $zip -Algorithm SHA256).Hash -ne $sha256.ToUpper()) {
        Remove-Item -Force $zip
        throw "SHA-256 mismatch for $zipName; download deleted."
    }
    Done "downloaded, SHA-256 verified"

    Write-Host "    Extracting to $StudioDir"
    $extract = Join-Path $Root "studio-extract"
    if (Test-Path $extract) { Remove-Item -Recurse -Force $extract }
    New-Item -ItemType Directory -Force -Path $extract | Out-Null
    tar.exe -xf $zip -C $extract
    $top = Get-ChildItem $extract -Directory | Select-Object -First 1
    if (-not $top -or -not (Test-Path (Join-Path $top.FullName "bin\studio64.exe"))) { throw "Unexpected ZIP layout." }
    Move-Item $top.FullName $StudioDir
    Remove-Item -Recurse -Force $extract, $zip
    if (-not (Test-Path (Join-Path $StudioDir "bin\studio64.exe"))) { throw "Android Studio was not found in $StudioDir." }

    # Start-menu shortcut for the current user.
    $shell = New-Object -ComObject WScript.Shell
    $lnk = $shell.CreateShortcut((Join-Path $env:APPDATA "Microsoft\Windows\Start Menu\Programs\Android Studio.lnk"))
    $lnk.TargetPath = Join-Path $StudioDir "bin\studio64.exe"
    $lnk.WorkingDirectory = Join-Path $StudioDir "bin"
    $lnk.Save()
    Done "installed, Start-menu shortcut added"
}

# Use Android Studio's bundled Java (JBR) for the SDK tools and Gradle.
$Jbr = Join-Path $StudioDir "jbr"
if (Test-Path (Join-Path $Jbr "bin\java.exe")) { $env:JAVA_HOME = $Jbr }

# 2. SDK command-line tools ------------------------------------------------------------
Step "Android SDK command-line tools -> $Sdk\cmdline-tools\latest"
$CmdTools = Join-Path $Sdk "cmdline-tools\latest"
$SdkManager = Join-Path $CmdTools "bin\sdkmanager.bat"
if (Test-Path $SdkManager) {
    Done "already installed"
} else {
    $repoXml = [xml](Invoke-WebRequest -UseBasicParsing "https://dl.google.com/android/repository/repository2-3.xml").Content
    $pkg = $repoXml.GetElementsByTagName("remotePackage") | Where-Object { $_.path -eq "cmdline-tools;latest" } | Select-Object -First 1
    $archive = $pkg.archives.archive | Where-Object { $_.'host-os' -eq "windows" } | Select-Object -First 1
    if (-not $archive) { throw "Could not find the Windows command-line tools in Google's repository index." }
    $url = "https://dl.google.com/android/repository/" + $archive.complete.url
    $zip = Join-Path $Root "cmdline-tools.zip"
    $tmp = Join-Path $Root "cmdline-tools-extract"
    Write-Host "    Downloading $url"
    Invoke-WebRequest -UseBasicParsing $url -OutFile $zip
    $expected = $archive.complete.checksum.'#text'
    if (-not $expected) { $expected = $archive.complete.checksum }
    $actual = (Get-FileHash $zip -Algorithm SHA1).Hash
    if ($expected -and ($actual -ne $expected.ToUpper())) { throw "Checksum mismatch for command-line tools download." }
    if (Test-Path $tmp) { Remove-Item -Recurse -Force $tmp }
    Expand-Archive $zip -DestinationPath $tmp
    New-Item -ItemType Directory -Force -Path (Split-Path $CmdTools) | Out-Null
    Move-Item (Join-Path $tmp "cmdline-tools") $CmdTools
    Remove-Item -Recurse -Force $tmp, $zip
    Done "installed (checksum verified)"
}

# 3. Licenses + SDK packages ----------------------------------------------------------------
Step "Accepting Android SDK licenses"
$yes = @("y") * 30
$yes | & $SdkManager --sdk_root="$Sdk" --licenses | Out-Null
Done "licenses accepted"

Step "Finding the latest stable Android platform"
# Newer SDK tools list packages as "platforms/android-36"; older ones as "platforms;android-36".
$list = & $SdkManager --sdk_root="$Sdk" --list 2>&1 | ForEach-Object { "$_" }
$apis = $list | ForEach-Object { if ($_ -match '^\s*platforms[;/]android-(\d+)\s') { [int]$Matches[1] } } | Sort-Object -Unique -Descending
$api = $null
foreach ($candidate in $apis) {
    if ($list -match "system-images[;/]android-$candidate[;/]google_apis[;/]x86_64\s") { $api = $candidate; break }
}
if (-not $api) { throw "No stable platform with an x86_64 emulator image was found." }
$buildTools = $list | ForEach-Object { if ($_ -match '^\s*build-tools[;/](\d+\.\d+\.\d+)\s') { $Matches[1] } } |
    Sort-Object { [version]$_ } -Unique | Select-Object -Last 1
Done "Android API $api, build-tools $buildTools"

$AndroidCli = Join-Path $CmdTools "bin\android.exe"
Step "Installing SDK packages (several GB, this takes a while)"
if (Test-Path $AndroidCli) {
    $packages = @("platform-tools", "platforms/android-$api", "build-tools/$buildTools", "emulator",
                  "system-images/android-$api/google_apis/x86_64")
    & $AndroidCli --sdk="$Sdk" sdk install @packages
} else {
    $packages = @("platform-tools", "platforms;android-$api", "build-tools;$buildTools", "emulator",
                  "system-images;android-$api;google_apis;x86_64")
    & $SdkManager --sdk_root="$Sdk" @packages
}
if ($LASTEXITCODE -ne 0) { throw "SDK install failed with exit code $LASTEXITCODE" }
foreach ($required in @("platform-tools\adb.exe", "emulator\emulator.exe", "platforms\android-$api")) {
    if (-not (Test-Path (Join-Path $Sdk $required))) { throw "Missing after install: $required" }
}
Done ($packages -join ", ")

# 4. Environment variables (current user) -------------------------------------------------
Step "Setting user environment variables"
[Environment]::SetEnvironmentVariable("ANDROID_HOME", $Sdk, "User")
[Environment]::SetEnvironmentVariable("ANDROID_SDK_ROOT", $Sdk, "User")
[Environment]::SetEnvironmentVariable("GRADLE_USER_HOME", $GradleDir, "User")
[Environment]::SetEnvironmentVariable("ANDROID_AVD_HOME", $AvdDir, "User")
if ($env:JAVA_HOME -eq $Jbr) { [Environment]::SetEnvironmentVariable("JAVA_HOME", $Jbr, "User") }

$userPath = [Environment]::GetEnvironmentVariable("Path", "User")
$parts = @()
if ($userPath) { $parts = $userPath.Split(";") | Where-Object { $_ } }
foreach ($dir in @((Join-Path $Sdk "platform-tools"), (Join-Path $Sdk "emulator"), (Join-Path $CmdTools "bin"))) {
    if ($parts -notcontains $dir) { $parts += $dir }
}
[Environment]::SetEnvironmentVariable("Path", ($parts -join ";"), "User")
$env:ANDROID_AVD_HOME = $AvdDir
Done "ANDROID_HOME, ANDROID_SDK_ROOT, GRADLE_USER_HOME, ANDROID_AVD_HOME, JAVA_HOME, PATH"

# 5. Emulator ------------------------------------------------------------------------------
Step "Creating emulator Orbit_Phone"
$AvdManager = Join-Path $CmdTools "bin\avdmanager.bat"
$existing = & $AvdManager list avd 2>$null
if ($existing -match "Name:\s+Orbit_Phone") {
    Done "already exists"
} else {
    $devices = (& $AvdManager list device -c 2>$null) | ForEach-Object { $_.Trim() }
    $device = @("pixel_8", "pixel_7", "pixel_6") | Where-Object { $devices -contains $_ } | Select-Object -First 1
    $avdArgs = @("create", "avd", "--name", "Orbit_Phone", "--package", "system-images;android-$api;google_apis;x86_64", "--force")
    if ($device) { $avdArgs += @("--device", $device) }
    "no" | & $AvdManager @avdArgs | Out-Null
    if (-not ((& $AvdManager list avd) -match "Name:\s+Orbit_Phone")) { throw "Emulator creation failed." }
    Done "created ($device, Android API $api)"
}

Step "Summary"
& (Join-Path $Sdk "platform-tools\adb.exe") version | Select-Object -First 1
& (Join-Path $Sdk "emulator\emulator.exe") -list-avds
Write-Host ""
Write-Host "Android setup finished. Open a NEW terminal so the environment variables apply." -ForegroundColor Green
Add-Content -Path $Log -Value "$(Get-Date -Format s) FINISHED"
