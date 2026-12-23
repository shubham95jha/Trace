<#
  Backs up everything needed to continue Trace on another PC, for example onto a USB drive.
  Run it from PowerShell in the project folder:

      powershell -ExecutionPolicy Bypass -File .\scripts\backup-project.ps1
      powershell -ExecutionPolicy Bypass -File .\scripts\backup-project.ps1 -Destination E:\ -SkipModels

  It writes <Destination>\Trace-backup\<date_time>\ with:
    trace-code.bundle      All code, docs and history, every branch (a git bundle). Not encrypted: it holds no
                           recordings, keys or passwords.
    private-data.tar.gpg   Encrypted with your password (AES-256, GnuPG). Holds your recordings, transcripts,
                           Trace dev database copies, MY-TASKS and NIGHT-PLAN, the speech-test scripts and
                           results, both signing keys, Claude's memory and chat history, the chats' notes folder,
                           and any changes not committed yet.
    RESTORE.md             How to put it all back on a new PC.
    SHA256SUMS.txt         Checksums, to spot a damaged copy.
    backup-project.ps1     This script.
  The models (~3 GB) go to <Destination>\Trace-backup\models\. They're copied only when they change, so later
  backups are quick.

  Password: you type it (hidden) twice. It is never shown, saved, logged or put on a command line. Nobody can
  recover it, so keep it in a password manager.

  Left out on purpose:
    - the release key's PASSWORD (keep that in your password manager, separately);
    - build output;
    - the side chats' worktree copies (45 GB; their committed work is all in the bundle);
    - models that lost the comparison tests.

  Why GnuPG and not 7-Zip: GnuPG ships with Git for Windows, which every PC working on this project needs anyway,
  so nothing extra has to be installed to make or open a backup. Its encrypted-file format (OpenPGP) is a standard,
  and any gpg on Windows, Mac or Linux can open it.
#>
param(
    [string]$Destination,
    [switch]$SkipModels,
    [System.Security.SecureString]$Password   # for testing; normally the script asks you
)

$ErrorActionPreference = 'Stop'
$started = Get-Date

function Write-Step([string]$text) { Write-Host ''; Write-Host "== $text" -ForegroundColor Cyan }
function Quote([string]$path) { '"' + $path + '"' }
function Format-Size([double]$bytes) {
    if ($bytes -ge 1GB) { '{0:N1} GB' -f ($bytes / 1GB) } elseif ($bytes -ge 1MB) { '{0:N0} MB' -f ($bytes / 1MB) } else { '{0:N0} KB' -f ($bytes / 1KB) }
}
function Get-FolderSize([string]$path) {
    if (-not (Test-Path $path)) { return 0 }
    $sum = (Get-ChildItem -LiteralPath $path -Recurse -File -Force -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum
    if ($sum) { $sum } else { 0 }
}
# UTF-8 without a byte-order mark and with "\n" line ends, so Git Bash tools (sha256sum -c) read the files cleanly.
function Write-TextFile([string]$path, [string]$text) {
    [IO.File]::WriteAllText($path, ($text -replace "`r`n", "`n"), (New-Object System.Text.UTF8Encoding $false))
}
function ConvertTo-Plain([System.Security.SecureString]$secure) {
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

# Windows PowerShell 5.1 turns a program's progress messages on stderr into errors, and with 'Stop' they would
# abort the backup. So programs run with 'Continue', and success is judged by their exit code instead.
function Invoke-Native([scriptblock]$block) {
    $saved = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & $block } finally { $ErrorActionPreference = $saved }
}

# Runs gpg with the password on its standard input, so it never appears on a command line.
# Two Windows traps handled here (both found while testing this script):
#  - PowerShell's own pipe adds "\r\n", and gpg would keep the "\r" as part of the password;
#  - .NET writes an invisible UTF-8 marker (BOM) at the start of a program's input when the console uses UTF-8.
# Either one silently changes the password, and the backup couldn't be opened by typing it on another PC.
function Invoke-GpgWithPassword([string]$arguments, [string]$secret) {
    $savedEncoding = [Console]::InputEncoding
    try {
        [Console]::InputEncoding = New-Object System.Text.UTF8Encoding $false   # no BOM
        $psi = New-Object System.Diagnostics.ProcessStartInfo
        $psi.FileName = $gpg
        $psi.Arguments = $arguments
        $psi.UseShellExecute = $false
        $psi.RedirectStandardInput = $true
        $process = [System.Diagnostics.Process]::Start($psi)
    } finally {
        [Console]::InputEncoding = $savedEncoding
    }
    $bytes = [Text.Encoding]::UTF8.GetBytes($secret + "`n")
    $process.StandardInput.BaseStream.Write($bytes, 0, $bytes.Length)
    $process.StandardInput.Close()
    $process.WaitForExit()
    $process.ExitCode
}

# ---------------------------------------------------------------- tools and paths
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
if (-not (Test-Path (Join-Path $repo '.git'))) { throw "Expected the Trace project at $repo, but there's no .git folder there." }

$gitCommand = Get-Command git -ErrorAction SilentlyContinue
if (-not $gitCommand) { throw 'Git for Windows is needed (it also provides gpg). Install it, then run this again.' }
$git = $gitCommand.Source
$gitHome = Split-Path (Split-Path $git)          # ...\Git\cmd\git.exe -> ...\Git
$gpg = Join-Path $gitHome 'usr\bin\gpg.exe'
if (-not (Test-Path $gpg)) { throw "Can't find gpg at $gpg (it comes with Git for Windows)." }
$tar = Join-Path $env:SystemRoot 'System32\tar.exe'
if (-not (Test-Path $tar)) { throw "Can't find Windows' tar at $tar." }

# ---------------------------------------------------------------- where to
if (-not $Destination) {
    $usbDrives = @(Get-CimInstance Win32_LogicalDisk -Filter 'DriveType=2')
    if ($usbDrives.Count -eq 1) {
        $drive = $usbDrives[0]
        $answer = Read-Host "Back up to the USB drive $($drive.DeviceID)\ ($($drive.VolumeName), $(Format-Size $drive.FreeSpace) free)? [Y/n]"
        if ($answer -eq '' -or $answer -match '^[yY]') { $Destination = $drive.DeviceID + '\' }
    }
    if (-not $Destination) { $Destination = Read-Host 'Where should the backup go? (for example E:\)' }
}
if (-not (Test-Path -LiteralPath $Destination -PathType Container)) { throw "Can't find the folder or drive '$Destination'. Nothing was written." }
$Destination = (Resolve-Path -LiteralPath $Destination).Path

if ([IO.Path]::GetPathRoot($Destination) -eq [IO.Path]::GetPathRoot($repo)) {
    Write-Warning ("$Destination is on the same drive as the project. That protects against deleting files by mistake, " +
        "but not against this disk failing or the PC being lost. A USB drive or another disk is better.")
}

# ---------------------------------------------------------------- password
if (-not $Password) {
    Write-Host 'Choose a password for the encrypted part. Use at least 12 characters, and save it in a password manager:'
    Write-Host 'if you lose it, nobody can open the backup.'
    $first = Read-Host 'Backup password' -AsSecureString
    $second = Read-Host 'Type it again' -AsSecureString
    if ((ConvertTo-Plain $first) -cne (ConvertTo-Plain $second)) { throw "The two passwords don't match. Nothing was written." }
    $Password = $first
}
$secret = ConvertTo-Plain $Password
if ($secret.Length -lt 12) { throw 'The password needs at least 12 characters. Nothing was written.' }

# ---------------------------------------------------------------- output folders
$backupRoot = Join-Path $Destination 'Trace-backup'
$stamp = Get-Date -Format 'yyyy-MM-dd_HHmm'
$out = Join-Path $backupRoot $stamp
if (Test-Path $out) { $out = Join-Path $backupRoot (Get-Date -Format 'yyyy-MM-dd_HHmmss') }
New-Item -ItemType Directory -Force -Path $out | Out-Null

# Private files are gathered in a temporary folder on THIS PC (where they already sit unencrypted) and
# deleted at the end, even if something fails. Nothing private reaches the destination unencrypted.
$work = Join-Path $env:TEMP ('trace-backup-' + [guid]::NewGuid().ToString('N').Substring(0, 8))
$stage = Join-Path $work 'stage'
New-Item -ItemType Directory -Force -Path $stage | Out-Null
$warnings = New-Object System.Collections.Generic.List[string]

try {
    # ------------------------------------------------------------ 1. code
    Write-Step 'Code and history (git bundle)'
    $bundle = Join-Path $out 'trace-code.bundle'
    Invoke-Native { & $git -C $repo bundle create -q $bundle --all }
    if ($LASTEXITCODE -ne 0) { throw 'git bundle create failed.' }
    Invoke-Native { & $git -C $repo bundle verify --quiet $bundle 2>&1 } | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'The bundle failed its check.' }
    $branchCount = @(Invoke-Native { & $git -C $repo for-each-ref refs/heads --format '%(refname)' }).Count
    Write-Host "Bundle checked: $branchCount branches."

    # Changes that aren't committed can't be in the bundle; save them as patches inside the encrypted part.
    $uncommitted = Join-Path $stage 'uncommitted'
    $worktrees = @(Invoke-Native { & $git -C $repo worktree list --porcelain } | Where-Object { $_ -like 'worktree *' } | ForEach-Object { $_.Substring(9) })
    $patchCount = 0
    $untrackedCount = 0
    foreach ($worktree in $worktrees) {
        if (-not (Test-Path $worktree)) { continue }
        $status = @(Invoke-Native { & $git -C $worktree status --porcelain })
        $tracked = @($status | Where-Object { $_ -and -not $_.StartsWith('??') })
        $untracked = @($status | Where-Object { $_ -and $_.StartsWith('??') -and $_ -ne '?? speech-test/' })
        if ($tracked.Count -eq 0 -and $untracked.Count -eq 0) { continue }
        New-Item -ItemType Directory -Force -Path $uncommitted | Out-Null
        $name = Split-Path $worktree -Leaf
        if ($tracked.Count -gt 0) {
            $patchFile = Join-Path $uncommitted "$name.patch"
            Invoke-Native { & $git -C $worktree diff HEAD --binary "--output=$patchFile" }
            $patchCount++
        }
        if ($untracked.Count -gt 0) {
            Write-TextFile (Join-Path $uncommitted "$name-untracked-files.txt") (($untracked -join "`n") + "`n")
            $untrackedCount += $untracked.Count
        }
    }
    if ($patchCount -gt 0) { Write-Host "$patchCount working copies have uncommitted changes: saved as patches in the encrypted part." }
    else { Write-Host 'No uncommitted changes to tracked files.' }
    if ($untrackedCount -gt 0) {
        $noun = if ($untrackedCount -eq 1) { "1 new file isn't" } else { "$untrackedCount new files aren't" }
        Write-Host "$noun in git yet. Names listed in uncommitted/ (not contents):"
        Get-ChildItem -LiteralPath $uncommitted -Filter '*-untracked-files.txt' | ForEach-Object { Get-Content -LiteralPath $_.FullName } |
            Select-Object -First 10 | ForEach-Object { Write-Host "  $($_.Substring(3))" }
    }

    # ------------------------------------------------------------ 2. private files from outside the project
    Write-Step 'Signing keys, Claude memory and notes'
    $keysDir = Join-Path $stage 'keys'
    New-Item -ItemType Directory -Force -Path $keysDir | Out-Null
    foreach ($key in 'debug.keystore', 'trace-release.jks') {
        $path = Join-Path $env:USERPROFILE ".android\$key"
        if (Test-Path $path) { Copy-Item -LiteralPath $path -Destination $keysDir; Write-Host "Key: $key" }
        else { $warnings.Add("$key wasn't found in $env:USERPROFILE\.android, so it isn't in this backup.") }
    }

    $extras = Join-Path $stage 'repo-extras'
    New-Item -ItemType Directory -Force -Path $extras | Out-Null
    $exclude = Join-Path $repo '.git\info\exclude'
    if (Test-Path $exclude) { Copy-Item -LiteralPath $exclude -Destination (Join-Path $extras 'git-info-exclude') }

    # Claude keeps memory and chat history in a folder named after the project's path, with every character
    # that isn't a letter or digit turned into "-". The side chats' folders start with the same name.
    $projectKey = $repo -replace '[^a-zA-Z0-9]', '-'
    $claudeProjects = Join-Path $env:USERPROFILE '.claude\projects'
    $claudeDirs = @()
    if (Test-Path $claudeProjects) {
        $claudeDirs = @(Get-ChildItem -LiteralPath $claudeProjects -Directory | Where-Object { $_.Name -eq $projectKey -or $_.Name -like "$projectKey-*" })
    }
    foreach ($dir in $claudeDirs) {
        # robocopy copies files that Claude still has open, and long paths; exit codes below 8 mean success.
        $target = Join-Path $stage "claude\projects\$($dir.Name)"
        Invoke-Native { & robocopy $dir.FullName $target /E /R:1 /W:1 /NFL /NDL /NJH /NJS /NP } | Out-Null
        if ($LASTEXITCODE -ge 8) { $warnings.Add("Some Claude files in $($dir.Name) couldn't be copied.") }
    }
    if ($claudeDirs.Count -eq 0) { $warnings.Add("No Claude memory folder found under $claudeProjects (expected $projectKey).") }
    else { Write-Host "Claude memory and chat history: $($claudeDirs.Count) folders." }

    # The chats' shared notes (QA reports, phone checklists, handovers) live in the Claude app's data folder.
    $notesDirs = @(Get-ChildItem -Path (Join-Path $env:LOCALAPPDATA 'Claude-Data\*\side-session-notes') -Directory -ErrorAction SilentlyContinue)
    foreach ($dir in $notesDirs) {
        $target = Join-Path $stage "claude\side-session-notes\$($dir.Parent.Name)"
        Invoke-Native { & robocopy $dir.FullName $target /E /R:1 /W:1 /NFL /NDL /NJH /NJS /NP } | Out-Null
        if ($LASTEXITCODE -ge 8) { $warnings.Add('Some of the chats'' notes couldn''t be copied.') }
    }
    if ($notesDirs.Count -gt 0) { Write-Host "Chats' notes folder: included." } else { $warnings.Add("The chats' notes folder wasn't found.") }

    # ------------------------------------------------------------ 3. restore guide
    $restore = @"
# Restoring Trace from this backup

Made $(Get-Date -Format 'd MMM yyyy, HH:mm') on $env:COMPUTERNAME, from ``$repo``.

## What's in this folder
- **trace-code.bundle:** all code, docs and history, every branch. Not encrypted (no recordings, keys or passwords).
- **private-data.tar.gpg:** encrypted with your backup password. Inside:
  - ``local-audio/``, ``test-audio/``: your recordings, transcripts, corrections and Trace dev database copies
  - ``MY-TASKS.md``, ``NIGHT-PLAN.md``, ``speech-test/``: task list, night log, first speech-test scripts and results
  - ``keys/``: ``debug.keystore`` (signs Trace dev) and ``trace-release.jks`` (signs the real Trace)
  - ``repo-extras/git-info-exclude``: keeps MY-TASKS.md and NIGHT-PLAN.md out of git
  - ``claude/projects/``: Claude's memory and chat history for this project
  - ``claude/side-session-notes/``: the chats' QA reports, phone checklists and handovers
  - ``uncommitted/``: changes that weren't committed yet, as patches (only if there were any)
- **..\models\**: the AI and speech models, shared by every backup in ``Trace-backup``.
- **SHA256SUMS.txt:** checksums. ``certutil -hashfile <file> SHA256`` should print the same value.

## On the new PC
1. **Install:** Git for Windows (it also gives you Git Bash and gpg), a JDK 17, the Android SDK (platform-tools
   and SDK 37), Python 3, ffmpeg, and the Claude app.
2. **Code.** In Git Bash, in the folder that should hold the project (ideally ``C:\Users\<you>\Desktop``):

       mkdir second && cd second && git init -q -b main
       git fetch --update-head-ok "<this backup folder>/trace-code.bundle" "refs/heads/*:refs/heads/*"
       git reset --hard main

   That gives you every branch, with ``main`` checked out.
3. **Private files.** In Git Bash, in this backup folder:

       gpg --decrypt private-data.tar.gpg > private-data.tar      # asks for your backup password
       mkdir restored && tar -xf private-data.tar -C restored

   Then move:
   - ``restored/local-audio``, ``test-audio``, ``speech-test``, ``MY-TASKS.md``, ``NIGHT-PLAN.md`` into the project folder;
   - ``restored/repo-extras/git-info-exclude`` to the project's ``.git/info/exclude``;
   - ``restored/keys/debug.keystore`` and ``trace-release.jks`` to ``%USERPROFILE%\.android\``;
   - ``restored/claude/projects/*`` to ``%USERPROFILE%\.claude\projects\``. Claude finds these by the project's
     path. If the new path differs (for example another Windows user name), rename the folders to match: the
     path with every character that isn't a letter or digit replaced by ``-``. For example,
     ``C:\Users\Shubham\Desktop\second`` becomes ``C--Users-Shubham-Desktop-second``.
   - Keep ``restored/claude/side-session-notes`` anywhere, for reference.

   **Then delete ``private-data.tar`` and ``restored``.** They're unencrypted.
4. **Release key password.** Add these two lines to ``%USERPROFILE%\.gradle\gradle.properties``, with the
   password from your password manager (write any ``\`` in it as ``\\``):

       trace.release.storeFile=C:/Users/<you>/.android/trace-release.jks
       trace.release.storePassword=<the release key password>

5. **Models.** Copy ``..\models\local-models\*`` to ``<project>\local-models\``, and ``..\models\speech-test-models\*``
   to ``<project>\speech-test\models\``.
6. **Build.** In Git Bash, in the project: ``bash scripts/get-sherpa-onnx.sh``, then
   ``./gradlew test assembleDebug assembleRelease``.
7. **Phone.** Plug it in and accept "Allow USB debugging" for the new PC. Because the debug key is the same,
   new Trace dev builds install over the old one and keep its notes.
8. **Claude.** Open the project folder in the Claude app. ``CLAUDE.md`` and ``docs/STATUS.md`` tell a new chat
   where things stand.
"@
    Write-TextFile (Join-Path $stage 'RESTORE.md') $restore
    Write-TextFile (Join-Path $out 'RESTORE.md') $restore

    # ------------------------------------------------------------ 4. pack and encrypt
    Write-Step 'Packing and encrypting your private files'
    $repoItems = @('local-audio', 'test-audio', 'MY-TASKS.md', 'NIGHT-PLAN.md', 'speech-test') | Where-Object { Test-Path (Join-Path $repo $_) }
    $stageItems = @(Get-ChildItem -LiteralPath $stage | ForEach-Object { $_.Name })
    $tarFile = Join-Path $work 'private-data.tar'
    $tarArgs = @('-cf', $tarFile,
        # Re-downloadable or rebuildable parts of speech-test; phone-test/audio only repeats test-audio.
        '--exclude', 'speech-test/models', '--exclude', 'speech-test/.venv', '--exclude', 'speech-test/android-tools',
        '--exclude', 'speech-test/phone-test/bin', '--exclude', 'speech-test/phone-test/lib',
        '--exclude', 'speech-test/phone-test/audio', '--exclude', '__pycache__',
        '-C', $repo) + $repoItems + @('-C', $stage) + $stageItems
    Invoke-Native { & $tar @tarArgs }
    if ($LASTEXITCODE -ne 0) { throw 'tar failed while packing the private files.' }
    $tarSize = (Get-Item $tarFile).Length

    $free = (New-Object IO.DriveInfo ([IO.Path]::GetPathRoot($out))).AvailableFreeSpace
    if ($free -lt $tarSize + 50MB) { throw "Not enough space on $Destination ($(Format-Size $free) free, about $(Format-Size $tarSize) needed)." }

    $encrypted = Join-Path $out 'private-data.tar.gpg'
    $gpgBase = '--batch --yes --quiet --pinentry-mode loopback --no-symkey-cache --passphrase-fd 0'
    $exit = Invoke-GpgWithPassword ("$gpgBase --symmetric --cipher-algo AES256 --s2k-mode 3 --s2k-digest-algo SHA512 " +
        "--s2k-count 65011712 --output $(Quote $encrypted) $(Quote $tarFile)") $secret
    if ($exit -ne 0) { throw "gpg couldn't encrypt the private files (exit code $exit)." }

    # A backup you can't open is worthless: decrypt it again here and compare byte for byte.
    Write-Step 'Checking the encrypted file opens with your password'
    $checkFile = Join-Path $work 'check.tar'
    $exit = Invoke-GpgWithPassword "$gpgBase --decrypt --output $(Quote $checkFile) $(Quote $encrypted)" $secret
    if ($exit -ne 0) { throw "The encrypted file couldn't be opened again (exit code $exit). Don't rely on this backup." }
    if ((Get-FileHash $checkFile).Hash -ne (Get-FileHash $tarFile).Hash) { throw "The re-opened file doesn't match. Don't rely on this backup." }
    $entryCount = @(Invoke-Native { & $tar -tf $checkFile }).Count
    Write-Host "Opens correctly: $entryCount files and folders inside."

    # ------------------------------------------------------------ 5. models
    if ($SkipModels) {
        Write-Step 'Models: skipped (-SkipModels)'
    } else {
        Write-Step 'Models (copied only when changed)'
        $modelsRoot = Join-Path $backupRoot 'models'
        $localModels = @('gemma-4-E2B-it.litertlm', 'embeddinggemma-2-text-270m.litertlm') | Where-Object { Test-Path (Join-Path $repo "local-models\$_") }
        $speechModels = Join-Path $repo 'speech-test\models'
        $needed = ($localModels | ForEach-Object { (Get-Item (Join-Path $repo "local-models\$_")).Length } | Measure-Object -Sum).Sum
        # hinglish-apex and english were dropped in decision 7, so they aren't backed up.
        $speechDirs = @(Get-ChildItem -LiteralPath $speechModels -Directory -ErrorAction SilentlyContinue | Where-Object { $_.Name -notin 'hinglish-apex', 'english' })
        foreach ($dir in $speechDirs) { $needed += Get-FolderSize $dir.FullName }
        $needed -= Get-FolderSize $modelsRoot
        $free = (New-Object IO.DriveInfo ([IO.Path]::GetPathRoot($out))).AvailableFreeSpace
        if ($needed -gt 0 -and $free -lt $needed + 50MB) {
            $warnings.Add("Models skipped: not enough space ($(Format-Size $free) free, about $(Format-Size $needed) needed).")
        } else {
            $localSource = Join-Path $repo 'local-models'
            $localTarget = Join-Path $modelsRoot 'local-models'
            if (@($localModels).Count -gt 0) {
                Invoke-Native { & robocopy $localSource $localTarget @localModels /R:1 /W:1 /NFL /NDL /NJH /NJS /NP } | Out-Null
                if ($LASTEXITCODE -ge 8) { $warnings.Add('Copying the AI models failed.') }
            }
            $speechTarget = Join-Path $modelsRoot 'speech-test-models'
            if (Test-Path $speechModels) {
                Invoke-Native { & robocopy $speechModels $speechTarget /E /XD hinglish-apex english /R:1 /W:1 /NFL /NDL /NJH /NJS /NP } | Out-Null
                if ($LASTEXITCODE -ge 8) { $warnings.Add('Copying the speech models failed.') }
            }
            Write-Host "Models folder: $(Format-Size (Get-FolderSize $modelsRoot))."
        }
    }

    # ------------------------------------------------------------ 6. checksums and a copy of this script
    Copy-Item -LiteralPath $PSCommandPath -Destination $out
    $sums = Get-ChildItem -LiteralPath $out -File | Where-Object { $_.Name -ne 'SHA256SUMS.txt' } | ForEach-Object {
        '{0}  {1}' -f (Get-FileHash $_.FullName).Hash.ToLower(), $_.Name
    }
    Write-TextFile (Join-Path $out 'SHA256SUMS.txt') (($sums -join "`n") + "`n")
}
catch {
    Write-Host ''
    Write-Host "Backup FAILED: $($_.Exception.Message)" -ForegroundColor Red
    Write-Host "The unfinished backup folder is $out. Delete it and run the script again." -ForegroundColor Red
    exit 1
}
finally {
    $secret = $null
    if (Test-Path $work) { Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue }
}

# ---------------------------------------------------------------- summary
Write-Step 'Done'
Get-ChildItem -LiteralPath $out -File | ForEach-Object { '  {0,-24} {1,10}' -f $_.Name, (Format-Size $_.Length) } | Write-Host
Write-Host "Saved in $out, in $([int]((Get-Date) - $started).TotalSeconds) s."
foreach ($w in $warnings) { Write-Warning $w }
Write-Host ''
Write-Host 'Remember:' -ForegroundColor Yellow
Write-Host '  - Keep the backup password in a password manager. Without it, the encrypted part can''t be opened.'
Write-Host '  - The release key''s own password is NOT in this backup. Keep it in your password manager too.'
Write-Host '  - Keep the drive away from this PC (a fire or theft takes both otherwise), and run this again weekly.'
Write-Host '  - Old dated folders are kept. Delete them yourself when the drive gets full.'
