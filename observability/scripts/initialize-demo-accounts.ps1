#Requires -Version 7.4
[CmdletBinding(DefaultParameterSetName = 'Existing')]
param(
    [Parameter(Mandatory)]
    [uri]$BaseUrl,
    [Parameter(Mandatory)]
    [string]$CredentialDirectory,
    [Parameter(Mandatory, ParameterSetName = 'Existing')]
    [string]$AdminReference,
    [Parameter(Mandatory, ParameterSetName = 'Fresh')]
    [string]$BackendJar,
    [Parameter(Mandatory, ParameterSetName = 'Fresh')]
    [string]$RunDirectory,
    [Parameter(Mandatory, ParameterSetName = 'Fresh')]
    [ValidateRange(1024, 65535)]
    [int]$ManagementPort,
    [string[]]$SystemKey = @()
)

$ErrorActionPreference = 'Stop'
if (-not $IsWindows -or $BaseUrl.Scheme -ne 'http' -or $BaseUrl.Host -ne '127.0.0.1' -or
    $BaseUrl.AbsolutePath -ne '/' -or $BaseUrl.Query -or $BaseUrl.Fragment -or $BaseUrl.UserInfo) {
    throw 'Expected Windows and a local platform URL such as http://127.0.0.1:9090.'
}
$platform = $BaseUrl.GetLeftPart([UriPartial]::Authority)
$credentialRoot = [IO.Path]::GetFullPath($CredentialDirectory)
$repository = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
if ($credentialRoot.Equals($repository, [StringComparison]::OrdinalIgnoreCase) -or
    $credentialRoot.StartsWith($repository + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Use a credential directory outside the worktree.'
}
$currentSid = [Security.Principal.WindowsIdentity]::GetCurrent().User

function Assert-PrivatePath([string]$Path) {
    $item = Get-Item -LiteralPath $Path
    if ($item.Attributes.HasFlag([IO.FileAttributes]::ReparsePoint)) { throw "Reparse point: $Path" }
    $acl = Get-Acl -LiteralPath $Path
    $rules = $acl.GetAccessRules($true, $true, [Security.Principal.SecurityIdentifier])
    if ($rules.Count -eq 0 -or @($rules | Where-Object { $_.IdentityReference -ne $currentSid }).Count) {
        throw "Expected an ACL restricted to the current Windows account: $Path"
    }
}

if (-not (Test-Path -LiteralPath $credentialRoot)) {
    $directory = [IO.Directory]::CreateDirectory($credentialRoot)
    $acl = [Security.AccessControl.DirectorySecurity]::new()
    $acl.SetAccessRuleProtection($true, $false)
    $rule = [Security.AccessControl.FileSystemAccessRule]::new(
        $currentSid, 'FullControl', 'ContainerInherit, ObjectInherit', 'None', 'Allow'
    )
    $acl.SetAccessRule($rule)
    Set-Acl -LiteralPath $directory.FullName -AclObject $acl
}
Assert-PrivatePath $credentialRoot

function New-DemoPassword {
    'Demo1!-' + [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(24))
}

function Get-LocalReference([string]$Username) {
    Join-Path $credentialRoot "$Username.json"
}

function Read-Reference([string]$Path) {
    Assert-PrivatePath $Path
    $reference = Get-Content -LiteralPath $Path -Raw | ConvertFrom-Json -AsHashtable
    if ($reference.baseUrl -ne $platform -or -not $reference.username -or -not $reference.password) {
        throw "Credential reference does not match the local platform: $Path"
    }
    $reference
}

function Save-Reference([string]$Path, [System.Collections.IDictionary]$Reference) {
    if (Test-Path -LiteralPath $Path) { Assert-PrivatePath $Path }
    $temporaryPath = Join-Path $credentialRoot ([IO.Path]::GetRandomFileName())
    [IO.File]::WriteAllText($temporaryPath, ($Reference | ConvertTo-Json -Compress))
    [IO.File]::Move($temporaryPath, $Path, $true)
}

function New-Reference([string]$Username) {
    $reference = [ordered]@{
        baseUrl = $platform
        username = $Username
        password = New-DemoPassword
        nextPassword = New-DemoPassword
    }
    Save-Reference (Get-LocalReference $Username) $reference
    $reference
}

function Invoke-Platform($Session, [string]$Path, [string]$Method = 'Get', [hashtable]$Body, [switch]$Form) {
    $arguments = @{
        Uri = "$platform$Path"
        Method = $Method
        WebSession = $Session
        NoProxy = $true
        MaximumRedirection = 0
        TimeoutSec = 8
        SkipHttpErrorCheck = $true
        StatusCodeVariable = 'httpStatus'
    }
    if ($Method -ne 'Get') {
        $csrf = Invoke-Platform $Session '/api/v1/auth/csrf'
        $arguments.Headers = @{ ([string]$csrf.headerName) = [string]$csrf.token }
        if ($Form) {
            $arguments.ContentType = 'application/x-www-form-urlencoded'
            $arguments.Body = $Body
        } else {
            $arguments.ContentType = 'application/json'
            $arguments.Body = ConvertTo-Json -InputObject $Body -Compress
        }
    }
    $response = Invoke-RestMethod @arguments
    if ($httpStatus -notin 200, 201 -or $response.code -ne 0) {
        throw "$Method $Path returned HTTP $httpStatus (platform code $($response.code))."
    }
    $response.data
}

function Open-Login([string]$Username, [string]$Password) {
    $session = [Microsoft.PowerShell.Commands.WebRequestSession]::new()
    $null = Invoke-Platform $session '/api/v1/auth/login' Post @{ username = $Username; password = $Password } -Form
    $session
}

function Confirm-Account([System.Collections.IDictionary]$Reference, [string]$Role, [string]$WritablePath) {
    try {
        $session = Open-Login $Reference.username $Reference.password
    } catch {
        # A previous execution may have changed the password before saving the new reference.
        if (-not $WritablePath -or -not $Reference.nextPassword -or $_.Exception.Message -notmatch 'returned HTTP 401') { throw }
        $session = Open-Login $Reference.username $Reference.nextPassword
        $Reference.password = $Reference.nextPassword
        $null = $Reference.Remove('nextPassword')
        Save-Reference $WritablePath $Reference
    }
    $account = Invoke-Platform $session '/api/v1/auth/me'
    if ($account.username -ne $Reference.username -or $account.roles -notcontains $Role) {
        throw "Unexpected identity or role for $($Reference.username)."
    }
    if ($account.mustChangePassword) {
        if (-not $WritablePath -or -not $Reference.nextPassword) {
            throw 'Complete the initial administrator password change and supply the updated reference.'
        }
        $null = Invoke-Platform $session '/api/v1/auth/change-password' Post @{
            oldPassword = $Reference.password
            newPassword = $Reference.nextPassword
        }
        $session = Open-Login $Reference.username $Reference.nextPassword
        $Reference.password = $Reference.nextPassword
        $null = $Reference.Remove('nextPassword')
        Save-Reference $WritablePath $Reference
        $account = Invoke-Platform $session '/api/v1/auth/me'
        if ($account.username -ne $Reference.username -or $account.mustChangePassword -or $account.roles -notcontains $Role) {
            throw "Password change verification failed for $($Reference.username)."
        }
    }
    @{ Session = $session; Account = $account }
}

$ownedProcess = $null
try {
    $adminWritable = $null
    if ($PSCmdlet.ParameterSetName -eq 'Fresh') {
        if ($BaseUrl.Port -lt 1024 -or $BaseUrl.Port -eq $ManagementPort) {
            throw 'Choose two distinct, unprivileged platform and management ports.'
        }
        if (Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue |
            Where-Object { $_.LocalPort -in $BaseUrl.Port, $ManagementPort }) {
            throw 'Platform or management port is already occupied.'
        }
        $runRoot = [IO.Path]::GetFullPath($RunDirectory)
        $jar = (Resolve-Path -LiteralPath $BackendJar).ProviderPath
        $java = (Get-Command java.exe -CommandType Application | Select-Object -First 1).Source
        $AdminReference = Get-LocalReference 'demo-obs-admin'
        if ((Test-Path -LiteralPath $runRoot) -or (Get-ChildItem -LiteralPath $credentialRoot -File)) {
            throw 'Fresh mode requires a new run directory and an empty credential directory.'
        }
        $null = [IO.Directory]::CreateDirectory($runRoot)
        $admin = New-Reference 'demo-obs-admin'
        $adminWritable = $AdminReference
        $database = (Join-Path $runRoot 'data/observability').Replace('\', '/')
        $environment = @{
            OBS_BACKEND_BIND_ADDRESS = '127.0.0.1'
            SERVER_PORT = [string]$BaseUrl.Port
            MANAGEMENT_SERVER_ADDRESS = '127.0.0.1'
            MANAGEMENT_SERVER_PORT = [string]$ManagementPort
            SPRING_DATASOURCE_URL = "jdbc:h2:file:${database};MODE=MySQL;DATABASE_TO_LOWER=TRUE"
            SPRING_DATASOURCE_USERNAME = 'sa'
            SPRING_DATASOURCE_PASSWORD = ''
            SPRING_SQL_INIT_MODE = 'always'
            SPRING_DATA_REDIS_HOST = '127.0.0.1'
            SPRING_DATA_REDIS_PORT = '1'
            MANAGEMENT_HEALTH_REDIS_ENABLED = 'false'
            OBS_BOOTSTRAP_ADMIN_USERNAME = $admin.username
            OBS_BOOTSTRAP_ADMIN_PASSWORD = $admin.password
        }
        $ownedProcess = Start-Process -FilePath $java -ArgumentList ('-jar "{0}"' -f $jar) -WorkingDirectory $runRoot `
            -Environment $environment -WindowStyle Hidden -PassThru `
            -RedirectStandardOutput (Join-Path $runRoot 'platform.out.log') `
            -RedirectStandardError (Join-Path $runRoot 'platform.err.log')
        $deadline = [datetime]::UtcNow.AddSeconds(90)
        do {
            $ownedProcess.Refresh()
            if ($ownedProcess.HasExited) { throw "The local platform exited. Check the logs in $runRoot." }
            $health = $null
            try {
                $health = Invoke-RestMethod "http://127.0.0.1:$ManagementPort/actuator/health" -NoProxy -TimeoutSec 2
            } catch [System.Net.Http.HttpRequestException], [System.OperationCanceledException] {
                # The management port is not available until the application has started.
            }
            if ($health.status -eq 'UP') { break }
            Start-Sleep -Milliseconds 500
        } while ([datetime]::UtcNow -lt $deadline)
        if ($health.status -ne 'UP') { throw "The local platform did not report UP. Check the logs in $runRoot." }
    } else {
        $admin = Read-Reference $AdminReference
    }

    $administrator = Confirm-Account $admin 'SUPER_ADMIN' $adminWritable
    [pscustomobject]@{
        Username = $admin.username
        Role = 'SUPER_ADMIN'
        CredentialReference = $AdminReference
        SystemKeys = $administrator.Account.readableSystemKeys
        PlatformPid = if ($ownedProcess) { $ownedProcess.Id }
    }
    $adminSession = $administrator.Session
    foreach ($definition in @(
        @{ Username = 'demo-obs-operator'; DisplayName = 'Demo Operator'; Role = 'OPERATOR' }
        @{ Username = 'demo-obs-reader'; DisplayName = 'Demo Reader'; Role = 'VIEWER' }
    )) {
        $name = $definition.Username
        $referencePath = Get-LocalReference $name
        $page = Invoke-Platform $adminSession "/api/v1/security/users?username=$name"
        $existing = $page.content | Where-Object { $_.username -ceq $name } | Select-Object -First 1
        if ($existing -and (-not $existing.enabled -or $existing.locked -or
            $existing.roles.Count -ne 1 -or $existing.roles -notcontains $definition.Role)) {
            throw "Existing account $name has a different status or role."
        }
        if (Test-Path -LiteralPath $referencePath) {
            $reference = Read-Reference $referencePath
            if ($reference.username -cne $name) { throw "Wrong account in $referencePath." }
        } elseif ($existing) {
            throw "Existing account $name lacks its protected credential reference."
        } else {
            $reference = New-Reference $name
        }
        if (-not $existing) {
            $existing = Invoke-Platform $adminSession '/api/v1/security/users' Post @{
                username = $name
                displayName = $definition.DisplayName
                password = $reference.password
                roles = @($definition.Role)
            }
        }
        $id = $existing.id
        if ($SystemKey.Count) {
            $grants = Invoke-Platform $adminSession "/api/v1/admin/system-scope?userId=$id"
            foreach ($key in ($SystemKey | Select-Object -Unique)) {
                if ($grants.systemKeys -notcontains $key) {
                    $grants = Invoke-Platform $adminSession '/api/v1/admin/system-scope' Post @{ userId = $id; systemKey = $key }
                }
            }
        }
        $verified = Confirm-Account $reference $definition.Role $referencePath
        foreach ($key in $SystemKey) {
            if ($verified.Account.readableSystemKeys -notcontains $key) { throw "Missing grant $key for $name." }
        }
        [pscustomobject]@{
            Username = $name
            Role = $definition.Role
            CredentialReference = $referencePath
            SystemKeys = $verified.Account.readableSystemKeys
        }
    }
} catch {
    if ($ownedProcess -and -not $ownedProcess.HasExited) {
        Write-Warning "Local platform remains running (PID $($ownedProcess.Id)). Logs are in $runRoot."
    }
    throw
}
