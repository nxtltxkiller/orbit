# Nitro engine: the tweak catalog plus apply / undo. Nothing changes unless -Action apply or undo is asked for.
# Every change records the previous state in <State>\undo.json first, so each tweak can be put back.
# Never touches: Defender, SmartScreen, Windows Update, firewall, UAC, drivers, Store, Xbox/Gaming Services, WebView2.
#
#   engine.ps1 -Action list                      status of every tweak (JSON)
#   engine.ps1 -Action plan  -Ids a,b            DRY RUN: prints what would change, changes nothing
#   engine.ps1 -Action apply -Ids a,b [-Admin|-User] [-RestorePoint]
#   engine.ps1 -Action undo  -Ids a,b | -Ids all
#   -TestRoot HKCU:\Software\NitroTest           registry writes go under this scratch key; everything else is simulated
param(
  [string]$Action = 'list',
  [string]$Ids = '',
  [switch]$Admin,
  [switch]$User,
  [switch]$RestorePoint,
  [string]$TestRoot = '',
  [string]$State = (Join-Path $env:USERPROFILE '.nitro'),
  [string]$Out = ''
)
$ErrorActionPreference = 'Stop'
$script:Log = New-Object System.Collections.ArrayList
function Say($m) { [void]$script:Log.Add([string]$m) }

# ---------- registry helpers ----------
function MapPath($p) {
  if ($TestRoot -and $p -match '^(HKCU|HKLM):\\(.*)$') { return "$TestRoot\$($matches[1])\$($matches[2])" }
  $p
}
function RegGet($path, $name) {
  $k = Get-Item -LiteralPath (MapPath $path) -ErrorAction SilentlyContinue
  if (-not $k) { return $null }
  $v = $k.GetValue($name, $null, 'DoNotExpandEnvironmentNames')
  if ($null -eq $v) { return $null }
  @{ type = $k.GetValueKind($name).ToString(); value = $v }
}
function RegSet($path, $name, $type, $value) {
  $p = MapPath $path
  if (-not (Test-Path -LiteralPath $p)) { New-Item -Path $p -Force | Out-Null }
  if ($type -eq 'Binary') { $value = [byte[]]@($value) }
  elseif ($type -eq 'MultiString') { $value = [string[]]@($value) }
  elseif ($type -eq 'DWord') { $value = [int]$value }
  New-ItemProperty -LiteralPath $p -Name $name -PropertyType $type -Value $value -Force | Out-Null
}
function Show($v) { if ($null -eq $v) { '(not set)' } elseif ($v -is [array]) { ($v | ForEach-Object { '{0:x2}' -f $_ }) -join ' ' } else { "$v" } }
function Same($a, $b) { (Show $a) -eq (Show $b) }

# ---------- catalog ----------
$CV = 'HKCU:\Software\Microsoft\Windows\CurrentVersion'
$POLU = 'HKCU:\Software\Policies\Microsoft\Windows'
$POLM = 'HKLM:\SOFTWARE\Policies\Microsoft\Windows'
$SVC = 'HKLM:\SYSTEM\CurrentControlSet\Services'
$MM = 'HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Multimedia\SystemProfile'
$HIGH_PERF = '8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c'
$ULTIMATE = 'e9a42b02-d5df-448d-aa00-03f14749eb61'

# Only these apps can ever be offered for removal (name or wildcard). Anything else is left alone.
$BLOAT = @(
  @('Microsoft.BingNews', 'Microsoft News', 'News app and its background refresh.'),
  @('Microsoft.BingWeather', 'Weather', 'Weather app.'),
  @('Microsoft.MicrosoftSolitaireCollection', 'Solitaire Collection', 'Card games with ads.'),
  @('Microsoft.MicrosoftOfficeHub', 'Microsoft 365 hub', 'Just an advert/link app for Office. Real Office is not touched.'),
  @('Microsoft.WindowsFeedbackHub', 'Feedback Hub', 'For sending feedback to Microsoft.'),
  @('Microsoft.GetHelp', 'Get Help', 'Microsoft support chat app.'),
  @('Microsoft.Getstarted', 'Tips', 'Windows tips app.'),
  @('Microsoft.WindowsMaps', 'Maps', 'Offline maps app.'),
  @('Microsoft.People', 'People', 'Old contacts app.'),
  @('Microsoft.Todos', 'Microsoft To Do', 'To-do list app.'),
  @('Microsoft.PowerAutomateDesktop', 'Power Automate', 'Office automation tool.'),
  @('Microsoft.Windows.DevHome', 'Dev Home', 'Developer dashboard.'),
  @('Clipchamp.Clipchamp', 'Clipchamp', 'Video editor. Keep it if you edit clips with it.'),
  @('MSTeams', 'Microsoft Teams', 'Starts in the background. Keep it if school or work uses Teams.'),
  @('MicrosoftTeams', 'Teams (personal)', 'Starts in the background. Keep it if you use Teams.'),
  @('Microsoft.OutlookForWindows', 'Outlook (new)', 'Mail app. Keep it if you read mail in it.'),
  @('Microsoft.YourPhone', 'Phone Link', 'Runs in the background all the time. Keep it if you link your phone.'),
  @('Microsoft.549981C3F5F10', 'Cortana', 'Old voice assistant.'),
  @('Microsoft.Copilot', 'Copilot app', 'AI assistant app.'),
  @('Microsoft.ZuneVideo', 'Movies & TV', 'Video store/player.'),
  @('Microsoft.ZuneMusic', 'Media Player', 'Plays music and video files. Keep it if you use it.'),
  @('Microsoft.MixedReality.Portal', 'Mixed Reality Portal', 'For VR headsets nobody has.'),
  @('Microsoft.SkypeApp', 'Skype', 'Discontinued.'),
  @('Microsoft.Microsoft3DViewer', '3D Viewer', '3D model viewer.'),
  @('Microsoft.Print3D', 'Print 3D', '3D printing app.'),
  @('Microsoft.3DBuilder', '3D Builder', '3D modelling app.'),
  @('Microsoft.Wallet', 'Wallet', 'Unused payment app.'),
  @('Microsoft.Messaging', 'Messaging', 'Old SMS app.'),
  @('Microsoft.OneConnect', 'Mobile Plans', 'Sells mobile data plans.'),
  @('MicrosoftCorporationII.QuickAssist', 'Quick Assist', 'Remote help tool. Keep it if someone fixes your PC remotely.'),
  @('AdobeSystemsIncorporated.AdobeCreativeCloudExpress', 'Adobe Express', 'Preinstalled Adobe promo app.'),
  @('king.com.*', 'King game', 'Preinstalled promo game.'),
  @('*.Disney*', 'Disney+', 'Preinstalled promo app.'),
  @('Facebook.*', 'Facebook / Instagram', 'Preinstalled promo app.'),
  @('BytedanceLtd.*', 'TikTok', 'Preinstalled promo app.'),
  @('AmazonVideo.PrimeVideo', 'Prime Video', 'Preinstalled promo app.'),
  @('*.LinkedInforWindows', 'LinkedIn', 'Preinstalled promo app.')
)
# Second guard: even if the list above were edited wrongly, these are never removed.
$NEVER_REMOVE = 'Store|Xbox|Gaming|DesktopAppInstaller|WebView|VCLibs|UI\.Xaml|NET\.Native|WindowsAppRuntime|SecHealth|4297127D64EC6|Minecraft|Edge|Photos|Calculator|Notepad|Terminal|Paint|ScreenSketch|AAD\.|AccountsControl|\.Client\.|ShellExperience|StartMenu|CBS|Realtek|AdvancedMicroDevices|NVIDIA|Intel'
# Startup entries that are never offered: security, and audio / GPU driver helpers.
$NEVER_STARTUP = 'SecurityHealth|Defender|^RtkAud|Realtek|^AMD|Radeon|StartAUEP|^Nv|NVIDIA|^Intel|igfx|ctfmon|Norton|Avast|^AVG|McAfee|Bitdefender|Kaspersky|ESET|Malwarebytes|Synaptics|ELAN'
$PERIPHERAL = 'razer|synapse|lghub|logi|steelseries|corsair|icue|wooting|glorious|pulsar|lamzu|zowie|hyperx|ngenuity|roccat|armoury'

function Hash8($s) {
  $sha = [Security.Cryptography.SHA1]::Create()
  (($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($s)) | Select-Object -First 5 | ForEach-Object { '{0:x2}' -f $_ }) -join '')
}

function Get-StartupItems {
  $run = 'Software\Microsoft\Windows\CurrentVersion\Run'
  $ok = 'Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved'
  $src = @(
    @("HKCU:\$run", "HKCU:\$ok\Run"),
    @("HKLM:\$run", "HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run"),
    @('HKLM:\SOFTWARE\WOW6432Node\Microsoft\Windows\CurrentVersion\Run', "HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run32"),
    @((Join-Path $env:APPDATA 'Microsoft\Windows\Start Menu\Programs\Startup'), "HKCU:\$ok\StartupFolder"),
    @((Join-Path $env:ProgramData 'Microsoft\Windows\Start Menu\Programs\StartUp'), "HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\StartupFolder")
  )
  # Same bytes Task Manager writes for "Disabled": 03 + the time it was switched off.
  $off = [byte[]](3, 0, 0, 0) + [BitConverter]::GetBytes([DateTime]::UtcNow.ToFileTimeUtc())
  foreach ($s in $src) {
    $names = @()
    if ($s[0] -like 'HK*') {
      $k = Get-Item -LiteralPath $s[0] -ErrorAction SilentlyContinue   # read the real key, even in test mode
      if ($k) { $names = $k.GetValueNames() | Where-Object { $_ } | ForEach-Object { @{ n = $_; cmd = [string]$k.GetValue($_) } } }
    } elseif (Test-Path -LiteralPath $s[0]) {
      $names = Get-ChildItem -LiteralPath $s[0] -File | Where-Object { $_.Name -ne 'desktop.ini' } | ForEach-Object { @{ n = $_.Name; cmd = $_.FullName } }
    }
    foreach ($e in $names) {
      if ($e.n -match $NEVER_STARTUP -or $e.cmd -match 'SecurityHealth|\\DriverStore\\') { continue }
      $nice = ($e.n -replace '\.lnk$', '' -replace '^MicrosoftEdgeAutoLaunch_.*', 'Microsoft Edge (auto launch)' -replace '^com\.(\w+)\.app$', '$1')
      $note = ''
      if ($e.n -match $PERIPHERAL) { $note = 'Mouse/keyboard software: without it your DPI, polling rate or lighting may reset.' }
      @{ id = 'su-' + (Hash8 ($s[0] + '|' + $e.n)); group = 'startup'; title = "Stop $nice starting with Windows"; gain = 'small'
        why = "Opens itself at every boot and sits in the background. You can still open it yourself. ($($e.cmd -replace '^"?([^"]+?\.(exe|lnk))"?.*$', '$1' | Split-Path -Leaf))"
        note = $note; reg = @(, @($s[1], $e.n, 'Binary', $off)); doneIf = 'odd'; after = 'reboot' }
    }
  }
}

function Find-Javaw {
  $roots = @(
    (Join-Path $env:LOCALAPPDATA 'Programs\Orbit\jre'), (Join-Path $env:USERPROFILE '.lunarclient\jre'),
    (Join-Path $env:LOCALAPPDATA 'Packages\Microsoft.4297127D64EC6_8wekyb3d8bbwe\LocalCache\Local\runtime'),
    (Join-Path ${env:ProgramFiles(x86)} 'Minecraft Launcher\runtime'), (Join-Path $env:ProgramFiles 'Java'),
    (Join-Path $env:ProgramFiles 'Eclipse Adoptium'), (Join-Path $env:ProgramFiles 'Microsoft'), (Join-Path $env:ProgramFiles 'Zulu'),
    (Join-Path $env:APPDATA 'PrismLauncher\java'), (Join-Path $env:APPDATA '.feather\runtime'), (Join-Path $env:APPDATA '.minecraft\runtime')
  )
  foreach ($r in $roots) {
    if (Test-Path -LiteralPath $r) { Get-ChildItem -LiteralPath $r -Recurse -Depth 6 -Filter javaw.exe -File -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName } }
  }
}

function Get-Catalog {
  $items = New-Object System.Collections.ArrayList
  $add = { param($h) [void]$items.Add($h) }

  # --- remove bloat apps (current user only; Windows keeps its copy so most can be put back) ---
  $installed = @(Get-AppxPackage -ErrorAction SilentlyContinue | Where-Object { -not $_.IsFramework -and -not $_.NonRemovable })
  foreach ($b in $BLOAT) {
    foreach ($p in ($installed | Where-Object { $_.Name -like $b[0] -and $_.Name -notmatch $NEVER_REMOVE })) {
      $title = $b[1]; if ($b[0] -match '\*') { $title = "$($b[1]) ($($p.Name))" }
      & $add @{ id = 'app-' + (Hash8 $p.Name); group = 'bloat'; title = "Remove $title"; why = $b[2]; gain = 'clean'; appx = $p.Name
        note = 'Frees disk space and stops its background tasks. No FPS change on its own.' }
    }
  }

  # --- startup and background ---
  foreach ($s in @(Get-StartupItems)) { & $add $s }
  & $add @{ id = 'bg-apps'; group = 'startup'; title = 'Stop Store apps running in the background'; gain = 'small'
    why = 'Store apps (News, Weather, Phone Link...) stop waking up when you are not using them.'
    note = 'Works fully on Windows 10. Windows 11 only partly honours it. Discord, Steam and other normal programs are not affected.'
    reg = @(@("$CV\BackgroundAccessApplications", 'GlobalUserDisabled', 'DWord', 1), @("$CV\Search", 'BackgroundAppGlobalToggle', 'DWord', 0)) }
  & $add @{ id = 'widgets'; group = 'startup'; title = 'Turn off Widgets and the News feed'; gain = 'small'; after = 'reboot'
    why = 'The taskbar news/weather panel keeps a browser process loaded and refreshes in the background.'
    reg = @(@('HKLM:\SOFTWARE\Policies\Microsoft\Dsh', 'AllowNewsAndInterests', 'DWord', 0), @("$POLM\Windows Feeds", 'EnableFeeds', 'DWord', 0)) }
  & $add @{ id = 'svc-search'; group = 'startup'; title = 'Turn off Windows Search indexing'; gain = 'tradeoff'; after = 'reboot'
    why = 'Stops the indexer reading your disk in the background.'
    note = 'Trade-off: searching for files from Start/Explorer gets slower. Apps still show up in Start search.'
    reg = @(, @("$SVC\WSearch", 'Start', 'DWord', 4)) }
  & $add @{ id = 'svc-sysmain'; group = 'startup'; title = 'Turn off SysMain (Superfetch)'; gain = 'placebo'; after = 'reboot'
    why = 'Stops Windows preloading apps it thinks you will open.'
    note = 'Honest: on an SSD this does next to nothing either way. It only matters on an old hard drive stuck at 100% disk use.'
    reg = @(, @("$SVC\SysMain", 'Start', 'DWord', 4)) }
  & $add @{ id = 'svc-spooler'; group = 'startup'; title = 'Turn off the Print Spooler'; gain = 'tradeoff'; after = 'reboot'
    why = 'One less service running, and one less thing for attackers to aim at.'
    note = 'Trade-off: printing and "Print to PDF" stop working until you undo this. Only tick it if you never print.'
    reg = @(, @("$SVC\Spooler", 'Start', 'DWord', 4)) }

  # --- privacy and telemetry ---
  $insider = 'Windows Insider preview builds need diagnostic data to keep receiving new builds.'
  & $add @{ id = 'tel-level'; group = 'privacy'; title = 'Send Microsoft the minimum diagnostic data'; gain = 'privacy'
    why = 'Sets diagnostic data to "Required only" and hides feedback nagging.'
    note = "No FPS change. Settings will show 'managed by your organisation' on that page. $insider"
    reg = @(@("$POLM\DataCollection", 'AllowTelemetry', 'DWord', 1), @("$POLM\DataCollection", 'DoNotShowFeedbackNotifications', 'DWord', 1)) }
  & $add @{ id = 'tel-svc'; group = 'privacy'; title = 'Turn off the telemetry service'; gain = 'privacy'; after = 'reboot'
    why = 'Stops "Connected User Experiences and Telemetry" (DiagTrack), which collects and uploads usage data.'
    note = "Tiny gain: it sometimes causes short CPU/disk blips. Windows Update and security are not affected. $insider"
    reg = @(@("$SVC\DiagTrack", 'Start', 'DWord', 4), @("$SVC\dmwappushservice", 'Start', 'DWord', 4)) }
  & $add @{ id = 'tel-tasks'; group = 'privacy'; title = 'Turn off telemetry scheduled tasks'; gain = 'privacy'
    why = 'Stops the Compatibility Appraiser and Customer Experience tasks that scan your PC on a schedule.'
    note = 'Small real gain: the Appraiser is a known cause of random CPU/disk spikes.'
    tasks = @('\Microsoft\Windows\Application Experience\Microsoft Compatibility Appraiser', '\Microsoft\Windows\Application Experience\ProgramDataUpdater',
      '\Microsoft\Windows\Customer Experience Improvement Program\Consolidator', '\Microsoft\Windows\Customer Experience Improvement Program\UsbCeip',
      '\Microsoft\Windows\Feedback\Siuf\DmClient', '\Microsoft\Windows\Feedback\Siuf\DmClientOnScenarioDownload') }
  & $add @{ id = 'ad-id'; group = 'privacy'; title = 'Turn off the advertising ID'; gain = 'privacy'
    why = 'Apps can no longer use a per-user ID to target ads at you.'; reg = @(, @("$CV\AdvertisingInfo", 'Enabled', 'DWord', 0)) }
  & $add @{ id = 'tailored'; group = 'privacy'; title = 'Turn off tailored experiences'; gain = 'privacy'
    why = 'Microsoft stops using your diagnostic data to personalise tips and ads.'
    reg = @(, @("$CV\Privacy", 'TailoredExperiencesWithDiagnosticDataEnabled', 'DWord', 0)) }
  $cdm = "$CV\ContentDeliveryManager"
  & $add @{ id = 'suggest'; group = 'privacy'; title = 'No ads, suggestions or surprise apps'; gain = 'clean'
    why = 'Stops Windows quietly installing promo apps (Candy Crush, TikTok) and showing ads in Start, Settings and the lock screen.'
    reg = @(@($cdm, 'SilentInstalledAppsEnabled', 'DWord', 0), @($cdm, 'SystemPaneSuggestionsEnabled', 'DWord', 0), @($cdm, 'SoftLandingEnabled', 'DWord', 0),
      @($cdm, 'SubscribedContent-338388Enabled', 'DWord', 0), @($cdm, 'SubscribedContent-338389Enabled', 'DWord', 0),
      @($cdm, 'SubscribedContent-353694Enabled', 'DWord', 0), @($cdm, 'SubscribedContent-353696Enabled', 'DWord', 0),
      @("$CV\Explorer\Advanced", 'Start_IrisRecommendations', 'DWord', 0)) }
  & $add @{ id = 'bing'; group = 'privacy'; title = 'Start menu search stays on your PC'; gain = 'small'; after = 'signout'
    why = 'Removes Bing web results from Start search, so what you type is not sent online and results appear faster.'
    reg = @(@("$POLU\Explorer", 'DisableSearchBoxSuggestions', 'DWord', 1), @("$CV\Search", 'BingSearchEnabled', 'DWord', 0)) }
  & $add @{ id = 'activity'; group = 'privacy'; title = 'Turn off activity history'; gain = 'privacy'
    why = 'Windows stops recording which apps and files you open and uploading that timeline.'
    reg = @(@("$POLM\System", 'EnableActivityFeed', 'DWord', 0), @("$POLM\System", 'PublishUserActivities', 'DWord', 0), @("$POLM\System", 'UploadUserActivities', 'DWord', 0)) }
  & $add @{ id = 'feedback'; group = 'privacy'; title = 'Stop "rate Windows" pop-ups'; gain = 'privacy'
    why = 'Windows stops asking you for feedback.'; reg = @(, @('HKCU:\Software\Microsoft\Siuf\Rules', 'NumberOfSIUFInPeriod', 'DWord', 0)) }
  & $add @{ id = 'copilot'; group = 'privacy'; title = 'Turn off Windows Copilot'; gain = 'privacy'; after = 'signout'
    why = 'Hides the built-in Copilot sidebar.'; note = 'Newer Windows 11 builds ship Copilot as an app instead: remove that under "Remove bloat apps".'
    reg = @(, @("$POLU\WindowsCopilot", 'TurnOffWindowsCopilot', 'DWord', 1)) }

  # --- gaming settings ---
  & $add @{ id = 'gamemode'; group = 'gaming'; title = 'Windows Game Mode on'; gain = 'real'
    why = 'Windows puts the game first and holds back updates and background work while you play.'
    reg = @(, @('HKCU:\Software\Microsoft\GameBar', 'AutoGameModeEnabled', 'DWord', 1)) }
  & $add @{ id = 'gamedvr'; group = 'gaming'; title = 'Turn off background recording (Game DVR)'; gain = 'real'
    why = 'Xbox Game Bar can record your gameplay in the background all the time, which costs FPS and adds frame-time spikes.'
    note = 'Game Bar itself stays installed. Clippers like Medal or Clutch are not affected.'
    reg = @(@('HKCU:\System\GameConfigStore', 'GameDVR_Enabled', 'DWord', 0), @("$CV\GameDVR", 'AppCaptureEnabled', 'DWord', 0)) }
  & $add @{ id = 'power'; group = 'gaming'; title = 'High performance power plan'; gain = 'real'; power = $true
    why = 'Stops Windows lowering CPU clocks and parking cores in the middle of a fight.'
    note = 'Biggest help on laptops and Balanced-plan PCs: fewer frame-time dips. Uses more power; on a laptop, plug in.' }
  $javaw = @(Find-Javaw | Select-Object -Unique)
  $gpus = 1; try { $gpus = @(Get-CimInstance Win32_VideoController -ErrorAction Stop).Count } catch {}
  $gpuReg = @(); foreach ($j in $javaw) { $gpuReg += , @('HKCU:\Software\Microsoft\DirectX\UserGpuPreferences', $j, 'String', 'GpuPreference=2;') }
  & $add @{ id = 'gpu'; group = 'gaming'; title = 'Run Minecraft on your fast GPU'; gain = 'real'; reg = $gpuReg
    why = 'Tells Windows to always give Java the high-performance graphics card, never the weak built-in one.'
    note = "Huge on laptops where Minecraft lands on the integrated chip. Does nothing on a PC with one GPU. Java found: $($javaw.Count)."
    unavailable = $(if ($gpus -lt 2) { 'This PC has one GPU, so there is nothing to choose.' } elseif (-not $javaw.Count) { 'No Java (javaw.exe) found yet. Launch Minecraft once, then come back.' } else { '' }) }
  & $add @{ id = 'hags'; group = 'gaming'; title = 'Hardware-accelerated GPU scheduling'; gain = 'tradeoff'; after = 'reboot'
    why = 'Lets the graphics card manage its own memory queue, which can shave a little input delay.'
    note = 'Mixed: helps some PCs, causes stutter on others (it is a normal Windows setting, Settings > Display > Graphics). Try it, play, undo if worse.'
    reg = @(, @('HKLM:\SYSTEM\CurrentControlSet\Control\GraphicsDrivers', 'HwSchMode', 'DWord', 2)) }
  & $add @{ id = 'mouse'; group = 'gaming'; title = 'Mouse acceleration off'; gain = 'small'; after = 'signout'
    why = 'Turns off "Enhance pointer precision" so the cursor moves the same distance every time.'
    note = 'Minecraft already reads raw mouse input in-game, so this is for menus, inventory and other games.'
    reg = @(@('HKCU:\Control Panel\Mouse', 'MouseSpeed', 'String', '0'), @('HKCU:\Control Panel\Mouse', 'MouseThreshold1', 'String', '0'), @('HKCU:\Control Panel\Mouse', 'MouseThreshold2', 'String', '0')) }
  & $add @{ id = 'visualfx'; group = 'gaming'; title = 'Visual effects: best performance'; gain = 'placebo'; after = 'signout'
    why = 'Turns off window animations and transparency on the desktop.'
    note = 'Honest: no in-game FPS on any gaming GPU. The desktop just feels snappier. Font smoothing is kept.'
    reg = @(@("$CV\Explorer\VisualEffects", 'VisualFXSetting', 'DWord', 2), @("$CV\Themes\Personalize", 'EnableTransparency', 'DWord', 0),
      @('HKCU:\Control Panel\Desktop\WindowMetrics', 'MinAnimate', 'String', '0'), @('HKCU:\Control Panel\Desktop', 'UserPreferencesMask', 'Binary', @(0x90, 0x12, 0x03, 0x80, 0x10, 0, 0, 0))) }

  # --- network ---
  & $add @{ id = 'dlvopt'; group = 'network'; title = 'Stop Windows uploading updates to strangers'; gain = 'real'
    why = 'Delivery Optimization shares update files with other PCs over your internet, eating upload and raising ping.'
    note = 'Updates and security patches still download normally, straight from Microsoft.'
    reg = @(, @("$POLM\DeliveryOptimization", 'DODownloadMode', 'DWord', 0)) }
  $q = "$POLM\QoS\Nitro Minecraft"
  & $add @{ id = 'qos'; group = 'network'; title = 'Network priority for Minecraft (QoS / DSCP 46)'; gain = 'small'; after = 'reboot'
    why = 'Marks every packet from javaw.exe as top priority, so the game goes first when the line is busy.'
    note = 'Honest: only helps if your router or Wi-Fi respects priority marks (WMM / QoS). Many home routers ignore them. It never hurts.'
    reg = @(@($q, 'Version', 'String', '1.0'), @($q, 'Application Name', 'String', 'javaw.exe'), @($q, 'Protocol', 'String', '*'),
      @($q, 'Local Port', 'String', '*'), @($q, 'Local IP', 'String', '*'), @($q, 'Local IP Prefix Length', 'String', '*'),
      @($q, 'Remote Port', 'String', '*'), @($q, 'Remote IP', 'String', '*'), @($q, 'Remote IP Prefix Length', 'String', '*'),
      @($q, 'DSCP Value', 'String', '46'), @($q, 'Throttle Rate', 'String', '-1'),
      @('HKLM:\SYSTEM\CurrentControlSet\Services\Tcpip\QoS', 'Do not use NLA', 'String', '1')) }
  & $add @{ id = 'netthrottle'; group = 'network'; title = 'Network throttling off'; gain = 'placebo'; after = 'reboot'
    why = 'Removes the packet limit Windows applies while media is playing, and gives games more of the CPU scheduler.'
    note = 'Honest: the throttle only exists while music/video plays, and is far above what Minecraft sends. Within measurement noise.'
    reg = @(@($MM, 'NetworkThrottlingIndex', 'DWord', -1), @($MM, 'SystemResponsiveness', 'DWord', 10)) }
  $nagle = @()
  foreach ($if in @(Get-ChildItem -LiteralPath 'HKLM:\SYSTEM\CurrentControlSet\Services\Tcpip\Parameters\Interfaces' -ErrorAction SilentlyContinue)) {
    $ip = $if.GetValue('DhcpIPAddress'); if (-not $ip) { $ip = @($if.GetValue('IPAddress'))[0] }
    if ($ip -and $ip -ne '0.0.0.0') {
      $p = $if.Name -replace '^HKEY_LOCAL_MACHINE', 'HKLM:'
      $nagle += , @($p, 'TcpAckFrequency', 'DWord', 1); $nagle += , @($p, 'TCPNoDelay', 'DWord', 1)
    }
  }
  & $add @{ id = 'nagle'; group = 'network'; title = "Nagle's algorithm off"; gain = 'placebo'; after = 'reboot'; reg = $nagle
    why = 'Sends small packets straight away instead of bundling them.'
    note = 'Honest: Minecraft already turns Nagle off on its own connection (TCP_NODELAY), so this changes nothing for Minecraft. It is here because every ping video has it.'
    unavailable = $(if (-not $nagle.Count) { 'No active network adapter found.' } else { '' }) }

  # --- Minecraft priority ---
  & $add @{ id = 'cpuprio'; group = 'minecraft'; title = 'Minecraft always gets High CPU priority'; gain = 'small'
    why = 'Windows starts javaw.exe at High priority every time, so background apps cannot take CPU time from the game.'
    note = 'Helps most when something else is busy (recording, streaming, a browser). Applies to every Java app. Realtime is deliberately not used: it freezes input.'
    reg = @(, @('HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Image File Execution Options\javaw.exe\PerfOptions', 'CpuPriorityClass', 'DWord', 3)) }
  & $add @{ id = 'priosep'; group = 'minecraft'; title = 'Foreground window gets longer CPU turns'; gain = 'placebo'; after = 'reboot'
    why = 'Sets Win32PrioritySeparation to 0x26: short, variable time slices with the biggest boost for the window you are in.'
    note = 'Honest: Windows already favours the foreground app. Any difference is within measurement noise.'
    reg = @(, @('HKLM:\SYSTEM\CurrentControlSet\Control\PriorityControl', 'Win32PrioritySeparation', 'DWord', 38)) }
  & $add @{ id = 'mmcss'; group = 'minecraft'; title = 'MMCSS "Games" profile to High'; gain = 'placebo'; after = 'reboot'
    why = 'Raises the CPU and GPU priority of the Windows multimedia "Games" task.'
    note = 'Honest: only programs that register with MMCSS use it, and Java does not. Harmless, but do not expect anything.'
    reg = @(@("$MM\Tasks\Games", 'GPU Priority', 'DWord', 8), @("$MM\Tasks\Games", 'Priority', 'DWord', 6), @("$MM\Tasks\Games", 'Scheduling Category', 'String', 'High')) }

  foreach ($t in $items) {
    $t.admin = [bool]($t.tasks -or (@($t.reg) | Where-Object { $_ -and $_[0] -like 'HKLM:*' }))
    foreach ($k in 'note', 'after', 'unavailable') { if (-not $t[$k]) { $t[$k] = '' } }
    # Nitro's advice for the row: do = go ahead, keep = leave it alone, you = depends on whether you use it.
    if (-not $t.rec) {
      $t.rec = if ($t.appx) { if ($t.why -match 'Keep it') { 'you' } else { 'do' } }
      elseif ($t.id -like 'su-*') {
        if ($t.note) { 'keep' }
        elseif ($t.title -match 'Lunar|Edge|Ollama|Rainmeter|Teams|OneDrive|Voicemod|Voice\.ai|Dawn|Epic|Steam|Adobe|Queue Helper|Spotify|Skype|Cortana|OnScreen') { 'do' }
        else { 'you' }
      }
      elseif ($t.gain -eq 'placebo') { 'keep' }
      elseif ($t.gain -eq 'tradeoff') { 'you' }
      else { 'do' }
    }
  }
  $items
}

# ---------- per-part state ----------
function ActiveScheme { $m = [regex]::Match((powercfg /getactivescheme | Out-String), '[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}'); if ($m.Success) { $m.Value.ToLower() } }
$script:TaskCache = @{}   # one slow lookup per task per action; cleared whenever something may have changed
function TaskOf($full) {
  if (-not $script:TaskCache.ContainsKey($full)) { $i = $full.LastIndexOf('\'); $script:TaskCache[$full] = Get-ScheduledTask -TaskPath $full.Substring(0, $i + 1) -TaskName $full.Substring($i + 1) -ErrorAction SilentlyContinue }
  $script:TaskCache[$full]
}

function RegDone($t, $r) {
  $cur = RegGet $r[0] $r[1]
  if ($t.doneIf -eq 'odd') { return [bool]($cur -and (@($cur.value)[0] -band 1)) }
  [bool]($cur -and (Same $cur.value $r[3]))
}
function Test-Done($t) {
  foreach ($r in @($t.reg)) { if ($r -and -not (RegDone $t $r)) { return $false } }
  foreach ($k in @($t.tasks)) { if ($k) { $x = TaskOf $k; if ($x -and $x.State -ne 'Disabled') { return $false } } }
  if ($t.appx) { return $false }   # only listed while installed
  if ($t.power -and @($HIGH_PERF, $ULTIMATE) -notcontains (ActiveScheme)) { return $false }
  $true
}
# Human-readable list of exactly what apply would do. This is the dry run.
function Get-Plan($t) {
  foreach ($r in @($t.reg)) {
    if (-not $r) { continue }
    $cur = RegGet $r[0] $r[1]; $now = $null; if ($cur) { $now = $cur.value }
    if (RegDone $t $r) { "keep  $($r[0])\$($r[1]) = $(Show $r[3]) (already set)" }
    else { "set   $($r[0])\$($r[1]) = $(Show $r[3])   (now: $(Show $now))" }
  }
  foreach ($k in @($t.tasks)) { if ($k) { $x = TaskOf $k; if (-not $x) { "skip  task $k (not on this PC)" } elseif ($x.State -eq 'Disabled') { "keep  task $k (already disabled)" } else { "disable scheduled task $k" } } }
  if ($t.appx) { "remove app $($t.appx) for this user (Windows keeps its copy when it has one)" }
  if ($t.power) { "power plan: $(ActiveScheme) -> $HIGH_PERF (High performance)" }
}

function Invoke-Apply($t) {
  $prev = @{ title = $t.title; admin = $t.admin; at = (Get-Date).ToString('s'); reg = @(); tasks = @() }
  $existed = @{}   # whether each key was there before we wrote anything, so undo can remove keys we created
  foreach ($r in @($t.reg)) {
    if (-not $r) { continue }
    if (-not $existed.ContainsKey($r[0])) { $existed[$r[0]] = (Test-Path -LiteralPath (MapPath $r[0])) }
    $cur = RegGet $r[0] $r[1]
    $prev.reg += @{ p = $r[0]; n = $r[1]; had = [bool]$cur; t = $(if ($cur) { $cur.type } else { $r[2] }); old = $(if ($cur) { $cur.value }); keyExisted = $existed[$r[0]] }
    if (-not (RegDone $t $r)) { RegSet $r[0] $r[1] $r[2] $r[3]; Say "set $($r[0])\$($r[1]) = $(Show $r[3])" }
  }
  foreach ($k in @($t.tasks)) {
    if (-not $k) { continue }
    $x = TaskOf $k; if (-not $x) { continue }
    $prev.tasks += @{ path = $k; wasEnabled = ($x.State -ne 'Disabled') }
    if ($x.State -ne 'Disabled') { if ($TestRoot) { Say "SIMULATED disable task $k" } else { $x | Disable-ScheduledTask | Out-Null; Say "disabled task $k" } }
  }
  if ($t.appx) {
    if ($t.appx -match $NEVER_REMOVE) { throw "Refusing to remove protected app $($t.appx)." }
    $p = Get-AppxPackage -Name $t.appx | Select-Object -First 1
    if ($p) {
      $prev.appx = @{ name = $p.Name; full = $p.PackageFullName; family = $p.PackageFamilyName; loc = $p.InstallLocation }
      if ($TestRoot) { Say "SIMULATED remove app $($p.PackageFullName)" } else { Remove-AppxPackage -Package $p.PackageFullName; Say "removed app $($p.Name)" }
    }
  }
  if ($t.power) {
    $prev.power = ActiveScheme
    if ($TestRoot) { Say 'SIMULATED power plan -> High performance' }
    else {
      if ((powercfg /list | Out-String) -notmatch $HIGH_PERF) { powercfg -duplicatescheme $HIGH_PERF $HIGH_PERF | Out-Null }
      powercfg /setactive $HIGH_PERF; if ($LASTEXITCODE) { throw 'Windows refused the power plan change.' }
      Say 'power plan -> High performance'
    }
  }
  $prev
}

function Invoke-Undo($prev) {
  foreach ($r in @($prev.reg)) {
    if (-not $r) { continue }
    $p = MapPath $r.p
    if ($r.had) { RegSet $r.p $r.n $r.t $r.old; Say "restored $($r.p)\$($r.n) = $(Show $r.old)" }
    elseif (Test-Path -LiteralPath $p) {
      Remove-ItemProperty -LiteralPath $p -Name $r.n -ErrorAction SilentlyContinue; Say "removed $($r.p)\$($r.n)"
      $k = Get-Item -LiteralPath $p
      if (-not $r.keyExisted -and $k.ValueCount -eq 0 -and $k.SubKeyCount -eq 0) { Remove-Item -LiteralPath $p }
    }
  }
  foreach ($k in @($prev.tasks)) {
    if ($k -and $k.wasEnabled) { if ($TestRoot) { Say "SIMULATED enable task $($k.path)" } else { $x = TaskOf $k.path; if ($x) { $x | Enable-ScheduledTask | Out-Null; Say "enabled task $($k.path)" } } }
  }
  if ($prev.appx -and $prev.appx.name) {
    $m = Join-Path ([string]$prev.appx.loc) 'AppxManifest.xml'
    if ($TestRoot) { Say "SIMULATED reinstall $($prev.appx.name)" }
    elseif (Get-AppxPackage -Name $prev.appx.name) { Say "$($prev.appx.name) is already installed" }
    elseif ($prev.appx.loc -and (Test-Path -LiteralPath $m)) { Add-AppxPackage -DisableDevelopmentMode -Register $m; Say "reinstalled $($prev.appx.name)" }
    else { Start-Process "ms-windows-store://pdp/?PFN=$($prev.appx.family)"; Say "Windows kept no copy of $($prev.appx.name): its Store page was opened so you can reinstall it." }
  }
  if ($prev.power) { if ($TestRoot) { Say "SIMULATED power plan -> $($prev.power)" } else { powercfg /setactive $prev.power; Say "power plan -> $($prev.power)" } }
}

# ---------- undo file ----------
function UndoPath { Join-Path $State 'undo.json' }
function Load-Undo {
  $h = @{}
  if (Test-Path -LiteralPath (UndoPath)) { $o = Get-Content -LiteralPath (UndoPath) -Raw | ConvertFrom-Json; foreach ($p in $o.PSObject.Properties) { $h[$p.Name] = $p.Value } }
  $h
}
function Save-Undo($h) {
  if (-not (Test-Path -LiteralPath $State)) { New-Item -ItemType Directory -Path $State -Force | Out-Null }
  $tmp = (UndoPath) + '.tmp'
  ConvertTo-Json $h -Depth 8 | Set-Content -LiteralPath $tmp -Encoding UTF8
  Move-Item -LiteralPath $tmp -Destination (UndoPath) -Force
}

function New-RestorePoint {
  if ($TestRoot) { Say 'SIMULATED system restore point'; return }
  $k = 'HKLM:\SOFTWARE\Microsoft\Windows NT\CurrentVersion\SystemRestore'; $n = 'SystemRestorePointCreationFrequency'
  try { Enable-ComputerRestore -Drive "$env:SystemDrive\" } catch { Say "could not switch System Protection on: $($_.Exception.Message)" }
  # Windows refuses a second restore point within 24 h unless this is 0. Put the old value back afterwards.
  $old = (Get-ItemProperty -LiteralPath $k -Name $n -ErrorAction SilentlyContinue).$n
  Set-ItemProperty -LiteralPath $k -Name $n -Value 0 -Type DWord
  try { Checkpoint-Computer -Description 'Nitro: before tweaks' -RestorePointType MODIFY_SETTINGS -WarningAction Stop; Say 'system restore point created' }
  finally { if ($null -eq $old) { Remove-ItemProperty -LiteralPath $k -Name $n -ErrorAction SilentlyContinue } else { Set-ItemProperty -LiteralPath $k -Name $n -Value $old -Type DWord } }
}

function InScope($isAdmin) { -not (($Admin -and -not $isAdmin) -or ($User -and $isAdmin)) }

# ---------- actions ----------
function Do-List {
  $script:TaskCache = @{}
  $undo = Load-Undo
  $cat = @(Get-Catalog)
  foreach ($t in $cat) {
    $done = $false; try { $done = Test-Done $t } catch {}
    [pscustomobject]@{ id = $t.id; group = $t.group; title = $t.title; why = $t.why; note = $t.note; gain = $t.gain; rec = $t.rec; admin = $t.admin; after = $t.after
      unavailable = $t.unavailable; done = $done; applied = $undo.ContainsKey($t.id); plan = @(Get-Plan $t) }
  }
  # Things Nitro changed that no longer show in the catalog (a removed app): still listed so they can be undone.
  $ids = @($cat | ForEach-Object { $_.id })
  foreach ($id in $undo.Keys) { if ($ids -notcontains $id) {
    [pscustomobject]@{ id = $id; group = 'bloat'; title = $undo[$id].title; why = 'Changed by Nitro earlier.'; note = ''; gain = 'clean'; admin = [bool]$undo[$id].admin; after = ''
      unavailable = ''; done = $true; applied = $true; plan = @() } } }
}
function Do-Apply($idList) {
  $script:TaskCache = @{}
  $errors = @(); $applied = @()
  if ($RestorePoint) { try { New-RestorePoint } catch { return @{ ok = $false; errors = @("Restore point failed, so nothing was changed: $($_.Exception.Message)"); applied = @(); log = @($script:Log) } } }
  foreach ($t in @(Get-Catalog)) {
    if ($idList -notcontains $t.id -or $t.unavailable -or -not (InScope $t.admin)) { continue }
    try {
      $prev = Invoke-Apply $t
      $u = Load-Undo; if (-not $u.ContainsKey($t.id)) { $u[$t.id] = $prev; Save-Undo $u }   # keep the first (original) state
      $applied += $t.id
    } catch { $errors += "$($t.title): $($_.Exception.Message)" }
  }
  @{ ok = ($errors.Count -eq 0); errors = $errors; applied = $applied; log = @($script:Log) }
}
function Do-Undo($idList) {
  $script:TaskCache = @{}
  $errors = @(); $undone = @(); $u = Load-Undo
  foreach ($id in @($u.Keys)) {
    if (($idList -notcontains 'all' -and $idList -notcontains $id) -or -not (InScope ([bool]$u[$id].admin))) { continue }
    try { Invoke-Undo $u[$id]; $u.Remove($id); Save-Undo $u; $undone += $id } catch { $errors += "$($u[$id].title): $($_.Exception.Message)" }
  }
  @{ ok = ($errors.Count -eq 0); errors = $errors; undone = $undone; log = @($script:Log) }
}

if ($MyInvocation.InvocationName -ne '.') {
  $list = @($Ids -split ',' | ForEach-Object { $_.Trim() } | Where-Object { $_ })
  try {
    $res = switch ($Action) {
      'list' { , @(Do-List) }
      'plan' { foreach ($t in @(Get-Catalog)) { if ($list -contains $t.id -or $list -contains 'all') { "`n[$($t.id)] $($t.title)$(if ($t.admin) { '  (needs admin)' })"; Get-Plan $t | ForEach-Object { "    $_" } } }; "`nDRY RUN: nothing was changed." }
      'apply' { Do-Apply $list }
      'undo' { Do-Undo $list }
      default { throw "Unknown action $Action" }
    }
  } catch { $res = @{ ok = $false; errors = @($_.Exception.Message); log = @($script:Log) } }
  if ($Action -eq 'plan') { $res; return }
  $json = ConvertTo-Json $res -Depth 8
  if ($Out) { Set-Content -LiteralPath $Out -Value $json -Encoding UTF8 } else { $json }
}
