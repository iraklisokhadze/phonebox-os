<#
.SYNOPSIS
  Turns APK files into a zip you flash from TWRP after PhoneBox OS, so the apps are built into the system.

.DESCRIPTION
  For apps that cannot be shipped in the public PhoneBox OS build (for example Spotify). Download the APKs
  yourself, then:

    .\make-app-pack.ps1 -Apk C:\Users\you\Downloads\Spotify.apk
    .\adb sideload phonebox-apps.zip          (TWRP > Advanced > ADB Sideload)

  Each APK becomes /system/app/<Name>/<Name>.apk with its native libraries. An addon.d script keeps the apps
  when PhoneBox OS is updated later. Use single .apk files (armeabi-v7a or "universal", Android 7.0 or older
  minimum), not split bundles (.apkm, .xapk, .apks).

.PARAMETER Apk
  One or more APK files. The app's folder name comes from the file name ("Spotify 9.0.apk" -> "Spotify").

.PARAMETER Out
  Zip to create. Default: phonebox-apps.zip in the current folder.
#>
param(
    [Parameter(Mandatory = $true)][string[]]$Apk,
    [string]$Out = "phonebox-apps.zip"
)

$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

# The installer TWRP runs (POSIX sh). Arguments from TWRP: API version, output pipe fd, path of this zip.
# PHONEBOX_TEST_SYSTEM replaces /system for testing on a PC.
$updateBinary = @'
#!/sbin/sh
OUTFD="/proc/self/fd/$2"
ZIP="$3"
SYS="${PHONEBOX_TEST_SYSTEM:-/system}"
TMP="${TMPDIR:-/tmp}/phonebox-apps"

ui_print() {
  if [ -w "$OUTFD" ]; then echo "ui_print $1" > "$OUTFD"; echo "ui_print" > "$OUTFD"; else echo "$1"; fi
}
fail() {
  ui_print "ERROR: $1"
  [ -z "$PHONEBOX_TEST_SYSTEM" ] && umount /system 2>/dev/null
  exit 1
}

ui_print "PhoneBox OS app pack"
if [ -z "$PHONEBOX_TEST_SYSTEM" ]; then
  mount /system 2>/dev/null
  mount -o remount,rw /system 2>/dev/null || mount -o rw /system 2>/dev/null
fi
[ -f "$SYS/build.prop" ] || fail "install PhoneBox OS first (no build.prop in $SYS)"
touch "$SYS/.phonebox-rw-test" 2>/dev/null || fail "cannot write to $SYS"
rm -f "$SYS/.phonebox-rw-test"

rm -rf "$TMP"
mkdir -p "$TMP"
unzip -o -q "$ZIP" 'apps/*' -d "$TMP" || fail "cannot unpack the apps"

LIST=""
for apk in "$TMP"/apps/*.apk; do
  [ -f "$apk" ] || continue
  name=$(basename "$apk" .apk)
  dir="$SYS/app/$name"
  ui_print "Installing $name"
  rm -rf "$dir"
  mkdir -p "$dir"
  cp "$apk" "$dir/$name.apk" || fail "cannot copy $name"
  LIST="$LIST
app/$name/$name.apk"
  # Native libraries go next to the APK, as for apps built into the system.
  for abi in armeabi-v7a armeabi; do
    rm -rf "$TMP/lib"
    mkdir -p "$TMP/lib"
    unzip -o -q -j "$apk" "lib/$abi/*.so" -d "$TMP/lib" 2>/dev/null
    if ls "$TMP"/lib/*.so >/dev/null 2>&1; then
      mkdir -p "$dir/lib/arm"
      for so in "$TMP"/lib/*.so; do
        cp "$so" "$dir/lib/arm/" || fail "cannot copy libraries of $name"
        LIST="$LIST
app/$name/lib/arm/$(basename "$so")"
      done
      ui_print "  libraries: $abi"
      break
    fi
  done
  find "$dir" -type d -exec chmod 755 {} \;
  find "$dir" -type f -exec chmod 644 {} \;
  chcon -R u:object_r:system_file:s0 "$dir" 2>/dev/null
done
[ -n "$LIST" ] || fail "no .apk files in apps/"

# Keep the apps when PhoneBox OS is reinstalled (LineageOS backuptool runs addon.d scripts).
mkdir -p "$SYS/addon.d"
ADDON="$SYS/addon.d/60-phonebox-apps.sh"
{
  echo '#!/sbin/sh'
  echo '# PhoneBox OS app pack: keeps these apps across PhoneBox OS updates.'
  echo '. /tmp/backuptool.functions'
  echo 'list_files() {'
  echo 'cat <<EOF'
  echo "$LIST" | sed '/^$/d'
  echo 'addon.d/60-phonebox-apps.sh'
  echo 'EOF'
  echo '}'
  echo 'case "$1" in'
  echo '  backup)'
  echo '    list_files | while read FILE DUMMY; do backup_file $S/"$FILE"; done ;;'
  echo '  restore)'
  echo '    list_files | while read FILE REPLACEMENT; do'
  echo '      R=""; [ -n "$REPLACEMENT" ] && R="$S/$REPLACEMENT"'
  echo '      [ -f "$C/$S/$FILE" ] && restore_file $S/"$FILE" "$R"'
  echo '    done ;;'
  echo '  post-restore)'
  echo '    list_files | while read FILE DUMMY; do'
  echo '      chmod 644 $S/"$FILE"; chmod 755 $(dirname $S/"$FILE")'
  echo '      chcon u:object_r:system_file:s0 $S/"$FILE" $(dirname $S/"$FILE") 2>/dev/null'
  echo '    done ;;'
  echo 'esac'
} > "$ADDON"
chmod 755 "$ADDON"
chcon u:object_r:system_file:s0 "$ADDON" 2>/dev/null

rm -rf "$TMP"
[ -z "$PHONEBOX_TEST_SYSTEM" ] && umount /system 2>/dev/null
ui_print "Done. Reboot to use the apps."
exit 0
'@

$Out = [System.IO.Path]::GetFullPath($Out)
if (Test-Path $Out) { Remove-Item $Out }

$names = @{}
$zip = [System.IO.Compression.ZipFile]::Open($Out, [System.IO.Compression.ZipArchiveMode]::Create)
try {
    function Add-Text($path, $text) {
        # Forward slashes in entry names and Unix line endings, or TWRP cannot run the installer.
        $entry = $zip.CreateEntry($path)
        $writer = New-Object System.IO.StreamWriter($entry.Open(), (New-Object System.Text.UTF8Encoding($false)))
        $writer.NewLine = "`n"
        $writer.Write(($text -replace "`r`n", "`n"))
        $writer.Close()
    }
    Add-Text "META-INF/com/google/android/update-binary" $updateBinary
    Add-Text "META-INF/com/google/android/updater-script" "# The installer is update-binary.`n"

    foreach ($file in $Apk) {
        $full = (Resolve-Path $file).Path
        $bytes = New-Object byte[] 2
        $fs = [System.IO.File]::OpenRead($full)
        [void]$fs.Read($bytes, 0, 2)
        $fs.Close()
        if ($bytes[0] -ne 0x50 -or $bytes[1] -ne 0x4B) { throw "$file is not an APK (zip) file" }
        $name = ([System.IO.Path]::GetFileNameWithoutExtension($full) -split '[^A-Za-z0-9]')[0]
        if (-not $name) { throw "cannot make an app name from $file; rename it, e.g. Spotify.apk" }
        if ($names.ContainsKey($name)) { throw "two APKs would both be named $name; rename one" }
        $names[$name] = $true
        [void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $full, "apps/$name.apk",
            [System.IO.Compression.CompressionLevel]::NoCompression)
        Write-Host "Added $name ($full)"
    }
} finally {
    $zip.Dispose()
}
Write-Host ""
Write-Host "Created $Out"
Write-Host "Flash it in TWRP after PhoneBox OS: Advanced > ADB Sideload, then: .\adb sideload `"$Out`""
