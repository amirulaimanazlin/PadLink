# Pretends to be the phone: sends a probe, then prints every PadLink beacon heard on UDP 47800.
# Run while the PC tray app is running:  powershell -ExecutionPolicy Bypass -File tools\listen-beacons.ps1
param([int]$Seconds = 5)

$client = New-Object System.Net.Sockets.UdpClient
$client.Client.SetSocketOption([System.Net.Sockets.SocketOptionLevel]::Socket, [System.Net.Sockets.SocketOptionName]::ReuseAddress, $true)
$client.Client.Bind((New-Object System.Net.IPEndPoint([System.Net.IPAddress]::Any, 47800)))
$client.EnableBroadcast = $true
$client.Client.ReceiveTimeout = 500

$probe = [System.Text.Encoding]::UTF8.GetBytes('{"app":"padlink","v":1,"type":"probe"}')
[void]$client.Send($probe, $probe.Length, (New-Object System.Net.IPEndPoint([System.Net.IPAddress]::Loopback, 47801)))

$deadline = (Get-Date).AddSeconds($Seconds)
$remote = New-Object System.Net.IPEndPoint([System.Net.IPAddress]::Any, 0)
while ((Get-Date) -lt $deadline) {
    try {
        $bytes = $client.Receive([ref]$remote)
        "{0:HH:mm:ss.fff}  from {1,-15}  {2}" -f (Get-Date), $remote.Address, [System.Text.Encoding]::UTF8.GetString($bytes)
    } catch [System.Net.Sockets.SocketException] { }
}
$client.Close()
