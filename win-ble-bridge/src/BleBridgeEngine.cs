using System;
using System.Collections.Generic;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Advertisement;
using Windows.Devices.Bluetooth.GenericAttributeProfile;
using Windows.Devices.Enumeration;

namespace SyncLyric.BleBridge
{
    internal interface IBleEngine : IDisposable
    {
        Task InitializeAsync();
        Task StartScanAsync();
        Task StopScanAsync();
        Task ConnectAsync(string address);
        Task DisconnectAsync();
        Task SendRemoteCommandAsync(string command);
        Task RequestLyricsAsync(string requestId, string trackKey, string title, string artist, long durationMs);
        Task EmitStatusAsync();
    }

    internal sealed class WinRtBleEngine : IBleEngine
    {
        private sealed class DiscoveredMeta
        {
            public string Kind;
            public string Name;
            public DateTime LastEmitUtc;
        }

        private readonly object _scanLock = new object();
        private readonly Dictionary<string, DiscoveredMeta> _seenDevices = new Dictionary<string, DiscoveredMeta>(StringComparer.OrdinalIgnoreCase);
        private readonly SemaphoreSlim _amsAttrLock = new SemaphoreSlim(1, 1);
        private readonly object _amsTrackLock = new object();
        private readonly SemaphoreSlim _lifecycleLock = new SemaphoreSlim(1, 1);
        private long _sessionGeneration = 0L;
        private volatile bool _disposed = false;

        private BluetoothAdapter _adapter;
        private BluetoothLEAdvertisementWatcher _watcher;

        private BluetoothLEDevice _device;
        private GattSession _gattSession;
        private GattDeviceService _activeService;

        // Android GATT mode
        private GattCharacteristic _androidTrackChar;
        private GattCharacteristic _androidStateChar;
        private GattCharacteristic _androidRemoteChar;
        private GattCharacteristic _androidLyricChar;
        private readonly BleChunkReassembler _trackReassembler = new BleChunkReassembler();
        private readonly BleChunkReassembler _lyricReassembler = new BleChunkReassembler();
        private int _lyricReqTransferId = 1;

        // iOS AMS mode
        private GattCharacteristic _amsEntityUpdateChar;
        private GattCharacteristic _amsEntityAttrChar;
        private GattCharacteristic _amsRemoteChar;
        private string _iosTitle = "";
        private string _iosArtist = "";
        private string _iosAlbum = "";
        private long _iosDurationMs = 0L;
        private string _iosPlayerName = "iOS AMS";

        private string _connectedAddress = "";
        private string _connectedName = "";
        private string _connectedKind = "";
        private int _mtu = 23;
        private bool _manualDisconnect = false;

        public async Task InitializeAsync()
        {
            string message = "";
            string adapterName = "";
            bool available = false;
            try
            {
                _adapter = await WinRtAsync.Await(BluetoothAdapter.GetDefaultAsync());
                if (_adapter != null && _adapter.IsLowEnergySupported)
                {
                    available = true;
                    adapterName = "Windows BLE (" + BleProtocol.FormatBluetoothAddress(_adapter.BluetoothAddress) + ")";
                    message = "本机蓝牙 BLE 适配器已就绪";
                }
                else
                {
                    available = false;
                    message = "当前电脑未检测到可用的低功耗蓝牙 (BLE) 适配器，请插入免驱蓝牙 5.x 适配器后重试";
                }
            }
            catch (Exception ex)
            {
                available = false;
                message = "蓝牙初始化失败：" + ex.Message;
            }

            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "ready" },
                { "adapterAvailable", available },
                { "adapterName", adapterName },
                { "message", message }
            });
        }

        public async Task StartScanAsync()
        {
            if (_adapter == null)
            {
                _adapter = await WinRtAsync.Await(BluetoothAdapter.GetDefaultAsync());
            }
            if (_adapter == null || !_adapter.IsLowEnergySupported)
            {
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "scan_state" },
                    { "scanning", false },
                    { "message", "未检测到本机蓝牙适配器，无法扫描设备" }
                });
                return;
            }

            await StopScanInternalAsync(emitStopped: false);

            lock (_scanLock)
            {
                _seenDevices.Clear();
            }

            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "scan_state" },
                { "scanning", true },
                { "message", "正在扫描附近蓝牙设备及已配对设备..." }
            });

            // 1. Emit already-paired BLE devices (including paired iPhones for AMS)
            try
            {
                string selector = BluetoothLEDevice.GetDeviceSelectorFromPairingState(true);
                DeviceInformationCollection pairedList = await WinRtAsync.Await(DeviceInformation.FindAllAsync(selector));
                if (pairedList != null)
                {
                    for (int i = 0; i < pairedList.Count; i++)
                    {
                        DeviceInformation info = pairedList[i];
                        BluetoothLEDevice dev = null;
                        try
                        {
                            dev = await WinRtAsync.Await(BluetoothLEDevice.FromIdAsync(info.Id));
                            if (dev != null)
                            {
                                string addr = BleProtocol.FormatBluetoothAddress(dev.BluetoothAddress);
                                string name = !string.IsNullOrWhiteSpace(dev.Name) ? dev.Name : info.Name;
                                string kind = await InferKindFromPairedDeviceAsync(dev, name);
                                string friendlyName = FormatFriendlyDeviceName(name, kind);
                                EmitDiscoveredDeviceIfChanged(addr, friendlyName, 0, true, kind);
                            }
                        }
                        catch
                        {
                            // Ignore transient enumeration error for offline paired devices
                        }
                        finally
                        {
                            if (dev != null) dev.Dispose();
                        }
                    }
                }
            }
            catch
            {
                // Ignore paired enumeration errors
            }

            // Windows can pair an iPhone through Classic Bluetooth without a BLE endpoint.
            try
            {
                const string addressProperty = "System.Devices.Aep.DeviceAddress";
                var classicDevices = await WinRtAsync.Await(DeviceInformation.FindAllAsync(
                    BluetoothDevice.GetDeviceSelectorFromPairingState(true),
                    new[] { addressProperty },
                    DeviceInformationKind.AssociationEndpoint));
                foreach (DeviceInformation info in classicDevices)
                {
                    object address;
                    ulong btAddress;
                    if (IsIosDeviceName(info.Name) && info.Properties.TryGetValue(addressProperty, out address)
                        && BleProtocol.TryParseBluetoothAddress(address as string, out btAddress))
                    {
                        EmitDiscoveredDeviceIfChanged(BleProtocol.FormatBluetoothAddress(btAddress), info.Name, 0, true, "ios_classic");
                    }
                }
            }
            catch
            {
                // Classic discovery is optional. Nearby BLE discovery can still run.
            }

            // Start active LE advertisement watcher.
            try
            {
                _watcher = new BluetoothLEAdvertisementWatcher();
                _watcher.ScanningMode = BluetoothLEScanningMode.Active;
                _watcher.Received += OnAdvertisementReceived;
                _watcher.Stopped += OnWatcherStopped;
                _watcher.Start();
            }
            catch (Exception ex)
            {
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "scan_state" },
                    { "scanning", false },
                    { "message", "启动蓝牙扫描失败：" + ex.Message }
                });
            }
        }

        public Task StopScanAsync()
        {
            return StopScanInternalAsync(emitStopped: true);
        }

        private Task StopScanInternalAsync(bool emitStopped)
        {
            BluetoothLEAdvertisementWatcher w = _watcher;
            _watcher = null;
            if (w != null)
            {
                try
                {
                    w.Received -= OnAdvertisementReceived;
                    w.Stopped -= OnWatcherStopped;
                    if (w.Status == BluetoothLEAdvertisementWatcherStatus.Started ||
                        w.Status == BluetoothLEAdvertisementWatcherStatus.Created)
                    {
                        w.Stop();
                    }
                }
                catch
                {
                }
            }
            if (emitStopped)
            {
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "scan_state" },
                    { "scanning", false },
                    { "message", "已停止扫描" }
                });
            }
            return Task.FromResult(0);
        }

        private void OnAdvertisementReceived(
            BluetoothLEAdvertisementWatcher sender,
            BluetoothLEAdvertisementReceivedEventArgs args)
        {
            try
            {
                string addr = BleProtocol.FormatBluetoothAddress(args.BluetoothAddress);
                string localName = args.Advertisement != null ? (args.Advertisement.LocalName ?? "") : "";
                bool isSyncLyric = false;
                if (args.Advertisement != null && args.Advertisement.ServiceUuids != null)
                {
                    for (int i = 0; i < args.Advertisement.ServiceUuids.Count; i++)
                    {
                        if (args.Advertisement.ServiceUuids[i] == BleProtocol.SyncLyricService)
                        {
                            isSyncLyric = true;
                            break;
                        }
                    }
                }

                string kind = isSyncLyric ? "android_synclyric" : InferKindFromName(localName, "unknown");
                if (!isSyncLyric && string.Equals(kind, "unknown", StringComparison.Ordinal) && string.IsNullOrWhiteSpace(localName))
                {
                    // Skip anonymous non-SyncLyric background beacons so scan list stays clean
                    return;
                }

                EmitDiscoveredDeviceIfChanged(addr, localName, args.RawSignalStrengthInDBm, false, kind);
            }
            catch
            {
            }
        }

        private void OnWatcherStopped(
            BluetoothLEAdvertisementWatcher sender,
            BluetoothLEAdvertisementWatcherStoppedEventArgs args)
        {
            if (ReferenceEquals(sender, _watcher))
            {
                _watcher = null;
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "scan_state" },
                    { "scanning", false },
                    { "message", "扫描已停止" }
                });
            }
        }

        private void EmitDiscoveredDeviceIfChanged(string address, string name, int rssi, bool paired, string kind)
        {
            DateTime now = DateTime.UtcNow;
            string effectiveName = string.IsNullOrWhiteSpace(name) ? ("BLE-" + address) : name;
            lock (_scanLock)
            {
                DiscoveredMeta prev;
                if (_seenDevices.TryGetValue(address, out prev))
                {
                    if (kind == "ios_classic" || (prev.Kind == "ios_classic" && kind == "unknown"))
                    {
                        return;
                    }
                    bool kindUpgraded = (prev.Kind != "android_synclyric" && kind == "android_synclyric")
                        || (prev.Kind != "ios_ams" && prev.Kind != "android_synclyric" && kind == "ios_ams");
                    bool nameDiscovered = prev.Name.StartsWith("BLE-", StringComparison.Ordinal) && !string.IsNullOrWhiteSpace(name);
                    bool agedOut = (now - prev.LastEmitUtc).TotalMilliseconds >= 3000.0;
                    if (!kindUpgraded && !nameDiscovered && !agedOut)
                    {
                        return;
                    }
                    if (!kindUpgraded && prev.Kind == "android_synclyric")
                    {
                        kind = "android_synclyric";
                    }
                    if (!string.IsNullOrWhiteSpace(name))
                    {
                        prev.Name = effectiveName;
                    }
                    prev.Kind = kind;
                    prev.LastEmitUtc = now;
                    effectiveName = prev.Name;
                }
                else
                {
                    _seenDevices[address] = new DiscoveredMeta
                    {
                        Kind = kind,
                        Name = effectiveName,
                        LastEmitUtc = now
                    };
                }
            }

            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "device" },
                { "address", address },
                { "name", effectiveName },
                { "rssi", rssi },
                { "paired", paired },
                { "kind", kind }
            });
        }

        private static bool IsIosDeviceName(string name)
        {
            return !string.IsNullOrWhiteSpace(name)
                && (name.IndexOf("iPhone", StringComparison.OrdinalIgnoreCase) >= 0
                    || name.IndexOf("iPad", StringComparison.OrdinalIgnoreCase) >= 0);
        }

        private static string InferKindFromName(string name, string fallback)
        {
            if (!string.IsNullOrWhiteSpace(name))
            {
                string lower = name.ToLowerInvariant();
                if (IsIosDeviceName(name) || lower.Contains("apple"))
                {
                    return "ios_ams";
                }
                if (lower.Contains("synclyric"))
                {
                    return "android_synclyric";
                }
            }
            return fallback;
        }

        private static async Task<string> InferKindFromPairedDeviceAsync(BluetoothLEDevice dev, string name)
        {
            string byName = InferKindFromName(name, "");
            if (!string.IsNullOrEmpty(byName))
            {
                return byName;
            }
            if (await HasCachedGattServiceAsync(dev, BleProtocol.SyncLyricService))
            {
                return "android_synclyric";
            }
            if (await HasCachedGattServiceAsync(dev, BleProtocol.AmsService))
            {
                return "ios_ams";
            }
            return "paired_ble";
        }

        private static async Task<bool> HasCachedGattServiceAsync(BluetoothLEDevice dev, Guid serviceUuid)
        {
            try
            {
                GattDeviceServicesResult res = await WinRtAsync.Await(
                    dev.GetGattServicesForUuidAsync(serviceUuid, BluetoothCacheMode.Cached)
                );
                bool found = res != null &&
                    res.Status == GattCommunicationStatus.Success &&
                    res.Services != null &&
                    res.Services.Count > 0;
                if (res != null && res.Services != null)
                {
                    for (int i = 0; i < res.Services.Count; i++)
                    {
                        try { res.Services[i].Dispose(); } catch { }
                    }
                }
                return found;
            }
            catch
            {
                return false;
            }
        }

        private static string FormatFriendlyDeviceName(string name, string kind)
        {
            if (string.Equals(kind, "ios_ams", StringComparison.Ordinal) && !IsIosDeviceName(name))
            {
                return string.IsNullOrWhiteSpace(name) ? "iPhone (BLE AMS)" : ("iPhone · " + name);
            }
            return name;
        }

        public async Task ConnectAsync(string address)
        {
            await _lifecycleLock.WaitAsync();
            try
            {
                await DisconnectInternalLocked(emitEvent: false, reason: "reconnecting");

                ulong btAddr;
                if (!BleProtocol.TryParseBluetoothAddress(address, out btAddr))
                {
                    JsonCodec.Emit(new Dictionary<string, object>
                    {
                        { "type", "connect_failed" },
                        { "address", address },
                        { "message", "无效的蓝牙 MAC 地址：" + address }
                    });
                    return;
                }

                await StopScanInternalAsync(emitStopped: _watcher != null);

                BluetoothLEDevice dev = await WinRtAsync.Await(BluetoothLEDevice.FromBluetoothAddressAsync(btAddr));
                if (dev == null)
                {
                    bool classicIos;
                    lock (_scanLock)
                    {
                        DiscoveredMeta discovered;
                        classicIos = _seenDevices.TryGetValue(BleProtocol.FormatBluetoothAddress(btAddr), out discovered)
                            && discovered.Kind == "ios_classic";
                    }
                    JsonCodec.Emit(new Dictionary<string, object>
                    {
                        { "type", "connect_failed" },
                        { "address", address },
                        { "message", classicIos
                            ? "Windows 已通过经典蓝牙配对此 iPhone，但没有可用的低功耗蓝牙连接。可尝试用 Windows「手机连接」配对 iPhone，再回 SyncLyric 扫描。"
                            : "无法打开低功耗蓝牙设备：" + address }
                    });
                    return;
                }

                Interlocked.Increment(ref _sessionGeneration);
                _device = dev;
                _manualDisconnect = false;
                _connectedAddress = address;
                _connectedName = !string.IsNullOrWhiteSpace(dev.Name) ? dev.Name : address;
                _device.ConnectionStatusChanged += OnDeviceConnectionStatusChanged;

                // Maintain connection and query ATT MTU
                try
                {
                    _gattSession = await WinRtAsync.Await(GattSession.FromDeviceIdAsync(dev.BluetoothDeviceId));
                    if (_gattSession != null)
                    {
                        _gattSession.MaintainConnection = true;
                        _gattSession.MaxPduSizeChanged += OnMaxPduSizeChanged;
                        _mtu = Math.Max(23, (int)_gattSession.MaxPduSize);
                    }
                    else
                    {
                        _mtu = 23;
                    }
                }
                catch
                {
                    _mtu = 23;
                }

                // Try SyncLyric Android GATT first
                GattDeviceServicesResult syncResult = await WinRtAsync.Await(
                    dev.GetGattServicesForUuidAsync(BleProtocol.SyncLyricService, BluetoothCacheMode.Uncached)
                );
                if (syncResult != null &&
                    syncResult.Status == GattCommunicationStatus.Success &&
                    syncResult.Services != null &&
                    syncResult.Services.Count > 0)
                {
                    bool ok = await SetupAndroidServiceAsync(syncResult.Services[0]);
                    if (ok) return;
                }

                // Fallback to Apple Media Service (iOS)
                GattDeviceServicesResult amsResult = await WinRtAsync.Await(
                    dev.GetGattServicesForUuidAsync(BleProtocol.AmsService, BluetoothCacheMode.Uncached)
                );
                if (amsResult != null &&
                    amsResult.Status == GattCommunicationStatus.Success &&
                    amsResult.Services != null &&
                    amsResult.Services.Count > 0)
                {
                    await SetupIosAmsServiceAsync(amsResult.Services[0]);
                    return;
                }

                string failMsg = IsIosDeviceName(_connectedName)
                    ? "已找到 iPhone 的低功耗蓝牙连接，但未发现 Apple 媒体服务（AMS）。请在 iPhone 上播放一首歌后重试。"
                    : "未发现 SyncLyric 或 Apple Media Service (AMS) 服务。若连接 Android，请先在手机端开启「蓝牙 BLE」同步。";
                await DisconnectInternalLocked(emitEvent: false, reason: "no_service");
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "connect_failed" },
                    { "address", address },
                    { "message", failMsg }
                });
            }
            catch (Exception ex)
            {
                DisconnectInternalLocked(emitEvent: false, reason: "connect_error").GetAwaiter().GetResult();
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "connect_failed" },
                    { "address", address },
                    { "message", "蓝牙连接失败：" + ex.Message }
                });
            }
            finally
            {
                _lifecycleLock.Release();
            }
        }

        private async Task<bool> SetupAndroidServiceAsync(GattDeviceService service)
        {
            _activeService = service;
            _connectedKind = "android_synclyric";
            _trackReassembler.Reset();
            _lyricReassembler.Reset();

            _androidTrackChar = await FindCharacteristicAsync(service, BleProtocol.CharTrackInfo);
            _androidStateChar = await FindCharacteristicAsync(service, BleProtocol.CharPlaybackState);
            _androidRemoteChar = await FindCharacteristicAsync(service, BleProtocol.CharRemoteCommand);
            _androidLyricChar = await FindCharacteristicAsync(service, BleProtocol.CharLyricTransfer);

            if (_androidTrackChar == null || _androidStateChar == null)
            {
                return false;
            }

            if (_androidTrackChar != null)
            {
                _androidTrackChar.ValueChanged += OnAndroidTrackValueChanged;
                await WinRtAsync.Await(
                    _androidTrackChar.WriteClientCharacteristicConfigurationDescriptorAsync(
                        GattClientCharacteristicConfigurationDescriptorValue.Notify
                    )
                );
            }
            if (_androidStateChar != null)
            {
                _androidStateChar.ValueChanged += OnAndroidStateValueChanged;
                await WinRtAsync.Await(
                    _androidStateChar.WriteClientCharacteristicConfigurationDescriptorAsync(
                        GattClientCharacteristicConfigurationDescriptorValue.Notify
                    )
                );
            }
            if (_androidLyricChar != null)
            {
                _androidLyricChar.ValueChanged += OnAndroidLyricValueChanged;
                await WinRtAsync.Await(
                    _androidLyricChar.WriteClientCharacteristicConfigurationDescriptorAsync(
                        GattClientCharacteristicConfigurationDescriptorValue.Notify
                    )
                );
            }

            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "connected" },
                { "address", _connectedAddress },
                { "name", _connectedName },
                { "kind", _connectedKind },
                { "mtu", _mtu }
            });

            // Immediate initial snapshot read
            try
            {
                GattReadResult trackRead = await WinRtAsync.Await(_androidTrackChar.ReadValueAsync(BluetoothCacheMode.Uncached));
                if (trackRead != null && trackRead.Status == GattCommunicationStatus.Success && trackRead.Value != null)
                {
                    HandleAndroidTrackBytes(WinRtAsync.FromBuffer(trackRead.Value));
                }
            }
            catch
            {
            }

            try
            {
                GattReadResult stateRead = await WinRtAsync.Await(_androidStateChar.ReadValueAsync(BluetoothCacheMode.Uncached));
                if (stateRead != null && stateRead.Status == GattCommunicationStatus.Success && stateRead.Value != null)
                {
                    HandleAndroidStateBytes(WinRtAsync.FromBuffer(stateRead.Value));
                }
            }
            catch
            {
            }

            return true;
        }

        private async Task SetupIosAmsServiceAsync(GattDeviceService service)
        {
            _activeService = service;
            GattOpenStatus openStatus = await WinRtAsync.Await(service.OpenAsync(GattSharingMode.SharedReadAndWrite));
            if (openStatus != GattOpenStatus.Success && openStatus != GattOpenStatus.AlreadyOpened)
            {
                throw new InvalidOperationException("无法打开 iPhone 媒体服务（AMS）：" + openStatus);
            }

            _connectedKind = "ios_ams";
            _connectedName = FormatFriendlyDeviceName(_connectedName, _connectedKind);
            _iosTitle = "";
            _iosArtist = "";
            _iosAlbum = "";
            _iosDurationMs = 0L;
            _iosPlayerName = "iOS AMS";

            _amsEntityUpdateChar = await FindCharacteristicAsync(service, BleProtocol.AmsEntityUpdate);
            _amsEntityAttrChar = await FindCharacteristicAsync(service, BleProtocol.AmsEntityAttribute);
            _amsRemoteChar = await FindCharacteristicAsync(service, BleProtocol.AmsRemoteCommand);

            if (_amsEntityUpdateChar == null)
            {
                throw new InvalidOperationException("已打开 iPhone 媒体服务（AMS），但未找到播放信息特征。");
            }

            // Apple Media Service requires encrypted link
            try { _amsEntityUpdateChar.ProtectionLevel = GattProtectionLevel.EncryptionRequired; } catch { }
            try { if (_amsEntityAttrChar != null) _amsEntityAttrChar.ProtectionLevel = GattProtectionLevel.EncryptionRequired; } catch { }
            try { if (_amsRemoteChar != null) _amsRemoteChar.ProtectionLevel = GattProtectionLevel.EncryptionRequired; } catch { }

            _amsEntityUpdateChar.ValueChanged += OnIosEntityUpdateValueChanged;
            GattCommunicationStatus cccdStatus = await WinRtAsync.Await(
                _amsEntityUpdateChar.WriteClientCharacteristicConfigurationDescriptorAsync(
                    GattClientCharacteristicConfigurationDescriptorValue.Notify
                )
            );
            if (cccdStatus != GattCommunicationStatus.Success)
            {
                throw new InvalidOperationException("无法订阅 iPhone 播放信息（AMS）：" + cccdStatus);
            }

            // Subscribe EntityIDPlayer (0x00): Name(0), PlaybackInfo(1), Volume(2)
            GattCommunicationStatus playerStatus = await WinRtAsync.Await(
                _amsEntityUpdateChar.WriteValueAsync(
                    WinRtAsync.ToBuffer(new byte[] { 0x00, 0x00, 0x01, 0x02 }),
                    GattWriteOption.WriteWithResponse
                )
            );

            // Subscribe EntityIDTrack (0x02): Artist(0), Album(1), Title(2), Duration(3)
            GattCommunicationStatus trackStatus = await WinRtAsync.Await(
                _amsEntityUpdateChar.WriteValueAsync(
                    WinRtAsync.ToBuffer(new byte[] { 0x02, 0x00, 0x01, 0x02, 0x03 }),
                    GattWriteOption.WriteWithResponse
                )
            );
            if (playerStatus != GattCommunicationStatus.Success || trackStatus != GattCommunicationStatus.Success)
            {
                throw new InvalidOperationException("iPhone 媒体服务（AMS）未接受播放信息订阅：" + playerStatus + "/" + trackStatus);
            }

            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "connected" },
                { "address", _connectedAddress },
                { "name", _connectedName },
                { "kind", _connectedKind },
                { "mtu", _mtu }
            });
            await ReadIosInitialTrackAsync(Interlocked.Read(ref _sessionGeneration));
        }

        private async Task ReadIosInitialTrackAsync(long generation)
        {
            lock (_amsTrackLock)
            {
                if (!string.IsNullOrWhiteSpace(_iosTitle)) return;
            }

            // Some iOS players send playback state but do not notify the current track on registration.
            string title = await ReadIosAttributeAsync(0x02, 0x02, generation);
            if (string.IsNullOrWhiteSpace(title)) return;

            string artist = await ReadIosAttributeAsync(0x02, 0x00, generation);
            string album = await ReadIosAttributeAsync(0x02, 0x01, generation);
            string duration = await ReadIosAttributeAsync(0x02, 0x03, generation);
            lock (_amsTrackLock)
            {
                if (_disposed || Interlocked.Read(ref _sessionGeneration) != generation
                    || !string.IsNullOrWhiteSpace(_iosTitle)) return;

                _iosTitle = title;
                if (artist != null) _iosArtist = artist;
                if (album != null) _iosAlbum = album;
                if (duration != null) _iosDurationMs = BleProtocol.ParseAmsDurationMs(duration);
                EmitIosTrack();
            }
        }

        private static async Task<GattCharacteristic> FindCharacteristicAsync(GattDeviceService service, Guid uuid)
        {
            GattCharacteristicsResult res = await WinRtAsync.Await(
                service.GetCharacteristicsForUuidAsync(uuid, BluetoothCacheMode.Uncached)
            );
            if (res != null &&
                res.Status == GattCommunicationStatus.Success &&
                res.Characteristics != null &&
                res.Characteristics.Count > 0)
            {
                return res.Characteristics[0];
            }
            return null;
        }

        private void OnMaxPduSizeChanged(GattSession sender, object args)
        {
            try
            {
                if (sender != null && ReferenceEquals(sender, _gattSession) && sender.MaxPduSize > 0)
                {
                    _mtu = Math.Max(23, (int)sender.MaxPduSize);
                }
            }
            catch
            {
            }
        }

        private void OnDeviceConnectionStatusChanged(BluetoothLEDevice sender, object args)
        {
            try
            {
                if (_disposed || sender == null || sender.ConnectionStatus != BluetoothConnectionStatus.Disconnected)
                {
                    return;
                }
                BluetoothLEDevice target = sender;
                long expectedGen = Interlocked.Read(ref _sessionGeneration);
                Task.Run(async delegate
                {
                    bool acquired = false;
                    try
                    {
                        if (_disposed) return;
                        await _lifecycleLock.WaitAsync();
                        acquired = true;
                        if (_disposed ||
                            !ReferenceEquals(_device, target) ||
                            Interlocked.Read(ref _sessionGeneration) != expectedGen ||
                            _manualDisconnect ||
                            target.ConnectionStatus != BluetoothConnectionStatus.Disconnected)
                        {
                            return;
                        }
                        await DisconnectInternalLocked(
                            emitEvent: true,
                            reason: "connection_lost",
                            knownAddress: _connectedAddress
                        );
                    }
                    catch (ObjectDisposedException)
                    {
                    }
                    catch
                    {
                    }
                    finally
                    {
                        if (acquired)
                        {
                            try { _lifecycleLock.Release(); } catch { }
                        }
                    }
                });
            }
            catch
            {
            }
        }

        private void OnAndroidTrackValueChanged(GattCharacteristic sender, GattValueChangedEventArgs args)
        {
            if (_disposed || !ReferenceEquals(sender, _androidTrackChar)) return;
            HandleAndroidTrackBytes(WinRtAsync.FromBuffer(args.CharacteristicValue));
        }

        private void HandleAndroidTrackBytes(byte[] packet)
        {
            byte[] complete = _trackReassembler.Accept(packet);
            if (complete == null) return;
            string json = Encoding.UTF8.GetString(complete);
            Dictionary<string, object> dict = JsonCodec.Deserialize(json);
            if (dict == null) return;

            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "track" },
                { "title", JsonCodec.GetString(dict, "title", "") },
                { "artist", JsonCodec.GetString(dict, "artist", "") },
                { "album", JsonCodec.GetString(dict, "album", "") },
                { "durationMs", JsonCodec.GetLong(dict, "durationMs", 0L) },
                { "sourcePackage", JsonCodec.GetString(dict, "sourcePackage", "") }
            });
        }

        private void OnAndroidStateValueChanged(GattCharacteristic sender, GattValueChangedEventArgs args)
        {
            if (_disposed || !ReferenceEquals(sender, _androidStateChar)) return;
            HandleAndroidStateBytes(WinRtAsync.FromBuffer(args.CharacteristicValue));
        }

        private static void HandleAndroidStateBytes(byte[] bytes)
        {
            string status;
            long posMs;
            float rate;
            int seq;
            if (!BleProtocol.DecodePlaybackState16(bytes, out status, out posMs, out rate, out seq))
            {
                return;
            }
            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "state" },
                { "status", status },
                { "positionMs", posMs },
                { "rate", rate }
            });
        }

        private void OnAndroidLyricValueChanged(GattCharacteristic sender, GattValueChangedEventArgs args)
        {
            if (_disposed || !ReferenceEquals(sender, _androidLyricChar)) return;
            byte[] packet = WinRtAsync.FromBuffer(args.CharacteristicValue);
            byte[] complete = _lyricReassembler.Accept(packet);
            if (complete == null) return;
            string json = Encoding.UTF8.GetString(complete);
            Dictionary<string, object> dict = JsonCodec.Deserialize(json);
            if (dict == null) return;

            string translated = dict.ContainsKey("translatedLrcContent") && dict["translatedLrcContent"] != null
                ? Convert.ToString(dict["translatedLrcContent"])
                : null;

            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "lyric_res" },
                { "requestId", JsonCodec.GetString(dict, "requestId", "") },
                { "trackKey", JsonCodec.GetString(dict, "trackKey", "") },
                { "provider", JsonCodec.GetString(dict, "provider", "none") },
                { "lrcContent", JsonCodec.GetString(dict, "lrcContent", "") },
                { "translatedLrcContent", translated }
            });
        }

        private void OnIosEntityUpdateValueChanged(GattCharacteristic sender, GattValueChangedEventArgs args)
        {
            if (_disposed || !ReferenceEquals(sender, _amsEntityUpdateChar)) return;
            byte[] raw = WinRtAsync.FromBuffer(args.CharacteristicValue);
            if (raw == null || raw.Length < 3) return;
            long expectedGen = Interlocked.Read(ref _sessionGeneration);
            Task.Run(async delegate
            {
                await ProcessIosEntityUpdateAsync(raw, expectedGen);
            });
        }

        private async Task ProcessIosEntityUpdateAsync(byte[] raw, long expectedGen)
        {
            if (_disposed || Interlocked.Read(ref _sessionGeneration) != expectedGen)
            {
                return;
            }
            byte entityId = raw[0];
            byte attrId = raw[1];
            byte flags = raw[2];
            bool truncated = (flags & 0x01) != 0;
            string val = Encoding.UTF8.GetString(raw, 3, raw.Length - 3);

            if (truncated)
            {
                val = await ReadIosAttributeAsync(entityId, attrId, expectedGen) ?? val;
            }

            if (_disposed || Interlocked.Read(ref _sessionGeneration) != expectedGen)
            {
                return;
            }

            if (entityId == 0x00)
            {
                if (attrId == 0x00)
                {
                    _iosPlayerName = string.IsNullOrWhiteSpace(val) ? "iOS AMS" : val;
                }
                else if (attrId == 0x01)
                {
                    string status;
                    float rate;
                    long posMs;
                    if (BleProtocol.ParseAmsPlaybackInfo(val, out status, out rate, out posMs))
                    {
                        JsonCodec.Emit(new Dictionary<string, object>
                        {
                            { "type", "state" },
                            { "status", status },
                            { "positionMs", posMs },
                            { "rate", rate }
                        });
                    }
                }
            }
            else if (entityId == 0x02)
            {
                lock (_amsTrackLock)
                {
                    if (_disposed || Interlocked.Read(ref _sessionGeneration) != expectedGen) return;
                    if (attrId == 0x00) _iosArtist = val ?? "";
                    else if (attrId == 0x01) _iosAlbum = val ?? "";
                    else if (attrId == 0x02) _iosTitle = val ?? "";
                    else if (attrId == 0x03) _iosDurationMs = BleProtocol.ParseAmsDurationMs(val);
                    EmitIosTrack();
                }
            }
        }

        private async Task<string> ReadIosAttributeAsync(byte entityId, byte attrId, long generation)
        {
            GattCharacteristic attrChar = _amsEntityAttrChar;
            if (attrChar == null || _disposed) return null;

            bool acquired = false;
            try
            {
                await _amsAttrLock.WaitAsync();
                acquired = true;
                if (_disposed || Interlocked.Read(ref _sessionGeneration) != generation) return null;

                GattCommunicationStatus writeStatus = await WinRtAsync.Await(attrChar.WriteValueAsync(
                    WinRtAsync.ToBuffer(new byte[] { entityId, attrId }), GattWriteOption.WriteWithResponse));
                if (writeStatus != GattCommunicationStatus.Success || _disposed
                    || Interlocked.Read(ref _sessionGeneration) != generation) return null;

                GattReadResult result = await WinRtAsync.Await(attrChar.ReadValueAsync(BluetoothCacheMode.Uncached));
                return result != null && result.Status == GattCommunicationStatus.Success && result.Value != null
                    ? Encoding.UTF8.GetString(WinRtAsync.FromBuffer(result.Value))
                    : null;
            }
            catch
            {
                return null;
            }
            finally
            {
                if (acquired)
                {
                    try { _amsAttrLock.Release(); } catch (ObjectDisposedException) { }
                }
            }
        }

        private void EmitIosTrack()
        {
            if (string.IsNullOrWhiteSpace(_iosTitle) && string.IsNullOrWhiteSpace(_iosArtist)) return;

            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "track" },
                { "title", _iosTitle },
                { "artist", _iosArtist },
                { "album", _iosAlbum },
                { "durationMs", _iosDurationMs },
                { "sourcePackage", _iosPlayerName }
            });
        }

        public async Task DisconnectAsync()
        {
            await _lifecycleLock.WaitAsync();
            try
            {
                _manualDisconnect = true;
                await DisconnectInternalLocked(emitEvent: true, reason: "user_disconnect");
            }
            finally
            {
                _lifecycleLock.Release();
            }
        }

        private Task DisconnectInternalLocked(bool emitEvent, string reason, string knownAddress = "")
        {
            Interlocked.Increment(ref _sessionGeneration);
            string prevAddress = !string.IsNullOrEmpty(knownAddress) ? knownAddress : _connectedAddress;

            if (_androidTrackChar != null)
            {
                try { _androidTrackChar.ValueChanged -= OnAndroidTrackValueChanged; } catch { }
                _androidTrackChar = null;
            }
            if (_androidStateChar != null)
            {
                try { _androidStateChar.ValueChanged -= OnAndroidStateValueChanged; } catch { }
                _androidStateChar = null;
            }
            if (_androidLyricChar != null)
            {
                try { _androidLyricChar.ValueChanged -= OnAndroidLyricValueChanged; } catch { }
                _androidLyricChar = null;
            }
            _androidRemoteChar = null;

            if (_amsEntityUpdateChar != null)
            {
                try { _amsEntityUpdateChar.ValueChanged -= OnIosEntityUpdateValueChanged; } catch { }
                _amsEntityUpdateChar = null;
            }
            _amsEntityAttrChar = null;
            _amsRemoteChar = null;

            if (_activeService != null)
            {
                try { _activeService.Dispose(); } catch { }
                _activeService = null;
            }
            if (_gattSession != null)
            {
                try
                {
                    _gattSession.MaxPduSizeChanged -= OnMaxPduSizeChanged;
                    _gattSession.MaintainConnection = false;
                    _gattSession.Dispose();
                }
                catch { }
                _gattSession = null;
            }
            if (_device != null)
            {
                try
                {
                    _device.ConnectionStatusChanged -= OnDeviceConnectionStatusChanged;
                    _device.Dispose();
                }
                catch { }
                _device = null;
            }

            _connectedAddress = "";
            _connectedName = "";
            _connectedKind = "";

            if (emitEvent)
            {
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "disconnected" },
                    { "address", prevAddress },
                    { "reason", reason }
                });
            }
            return Task.FromResult(0);
        }

        public async Task SendRemoteCommandAsync(string command)
        {
            byte opcode;
            if (!BleProtocol.EncodeRemoteCommand(command, out opcode))
            {
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "remote_ack" },
                    { "command", command },
                    { "ok", false }
                });
                return;
            }

            GattCharacteristic target = _connectedKind == "ios_ams" ? _amsRemoteChar : _androidRemoteChar;
            if (target == null)
            {
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "remote_ack" },
                    { "command", command },
                    { "ok", false }
                });
                return;
            }

            bool ok = false;
            try
            {
                GattWriteOption opt = (target.CharacteristicProperties & GattCharacteristicProperties.Write) != 0
                    ? GattWriteOption.WriteWithResponse
                    : GattWriteOption.WriteWithoutResponse;
                GattCommunicationStatus status = await WinRtAsync.Await(
                    target.WriteValueAsync(WinRtAsync.ToBuffer(new byte[] { opcode }), opt)
                );
                ok = status == GattCommunicationStatus.Success;
            }
            catch
            {
                ok = false;
            }

            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "remote_ack" },
                { "command", command },
                { "ok", ok }
            });
        }

        public async Task RequestLyricsAsync(string requestId, string trackKey, string title, string artist, long durationMs)
        {
            if (_connectedKind != "android_synclyric" || _androidRemoteChar == null)
            {
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "lyric_res" },
                    { "requestId", requestId },
                    { "trackKey", trackKey },
                    { "provider", "none" },
                    { "lrcContent", "" }
                });
                return;
            }

            try
            {
                var reqDict = new Dictionary<string, object>
                {
                    { "requestId", requestId },
                    { "trackKey", trackKey },
                    { "title", title },
                    { "artist", artist },
                    { "durationMs", durationMs }
                };
                byte[] utf8 = Encoding.UTF8.GetBytes(JsonCodec.Serialize(reqDict));
                byte tid = (byte)((_lyricReqTransferId++) & 0xFF);
                List<byte[]> packets = BleProtocol.EncodeLyricRequestPackets(utf8, tid, _mtu);
                GattWriteOption opt = (_androidRemoteChar.CharacteristicProperties & GattCharacteristicProperties.Write) != 0
                    ? GattWriteOption.WriteWithResponse
                    : GattWriteOption.WriteWithoutResponse;

                for (int i = 0; i < packets.Count; i++)
                {
                    GattCommunicationStatus st = await WinRtAsync.Await(
                        _androidRemoteChar.WriteValueAsync(WinRtAsync.ToBuffer(packets[i]), opt)
                    );
                    if (st != GattCommunicationStatus.Success)
                    {
                        JsonCodec.Emit(new Dictionary<string, object>
                        {
                            { "type", "lyric_res" },
                            { "requestId", requestId },
                            { "trackKey", trackKey },
                            { "provider", "none" },
                            { "lrcContent", "" }
                        });
                        return;
                    }
                }
            }
            catch
            {
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "lyric_res" },
                    { "requestId", requestId },
                    { "trackKey", trackKey },
                    { "provider", "none" },
                    { "lrcContent", "" }
                });
            }
        }

        public Task EmitStatusAsync()
        {
            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "status" },
                { "adapterAvailable", _adapter != null && _adapter.IsLowEnergySupported },
                { "connected", !string.IsNullOrEmpty(_connectedAddress) },
                { "address", _connectedAddress },
                { "name", _connectedName },
                { "kind", _connectedKind },
                { "mtu", _mtu },
                { "scanning", _watcher != null }
            });
            return Task.FromResult(0);
        }

        public void Dispose()
        {
            _disposed = true;
            try { StopScanInternalAsync(emitStopped: false).Wait(300); } catch { }
            bool acquired = false;
            try
            {
                acquired = _lifecycleLock.Wait(300);
                if (acquired)
                {
                    DisconnectInternalLocked(emitEvent: false, reason: "shutdown").Wait(300);
                }
            }
            catch { }
            finally
            {
                if (acquired)
                {
                    try { _lifecycleLock.Release(); } catch { }
                }
            }
            _amsAttrLock.Dispose();
            _lifecycleLock.Dispose();
        }
    }

    internal sealed class MockBleEngine : IBleEngine
    {
        private string _connectedAddress = "";
        private string _connectedName = "";
        private string _connectedKind = "";
        private long _mockPosMs = 32500L;
        private string _mockStatus = "PLAYING";
        private int _seq = 1;

        public Task InitializeAsync()
        {
            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "ready" },
                { "adapterAvailable", true },
                { "adapterName", "Mock WinRT BLE Adapter" },
                { "message", "模拟 BLE 适配器已就绪（--mock 模式）" }
            });
            return Task.FromResult(0);
        }

        public Task StartScanAsync()
        {
            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "scan_state" },
                { "scanning", true },
                { "message", "正在扫描模拟蓝牙设备..." }
            });
            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "device" },
                { "address", "AA:BB:CC:DD:EE:01" },
                { "name", "Mock Android Pixel" },
                { "rssi", -48 },
                { "paired", false },
                { "kind", "android_synclyric" }
            });
            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "device" },
                { "address", "AA:BB:CC:DD:EE:02" },
                { "name", "Mock iPhone 15" },
                { "rssi", -52 },
                { "paired", true },
                { "kind", "ios_ams" }
            });
            return Task.FromResult(0);
        }

        public Task StopScanAsync()
        {
            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "scan_state" },
                { "scanning", false },
                { "message", "已停止扫描" }
            });
            return Task.FromResult(0);
        }

        public Task ConnectAsync(string address)
        {
            if (string.Equals(address, "AA:BB:CC:DD:EE:01", StringComparison.OrdinalIgnoreCase))
            {
                _connectedAddress = "AA:BB:CC:DD:EE:01";
                _connectedName = "Mock Android Pixel";
                _connectedKind = "android_synclyric";
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "connected" },
                    { "address", _connectedAddress },
                    { "name", _connectedName },
                    { "kind", _connectedKind },
                    { "mtu", 247 }
                });

                // Exercise real C# chunking + reassembly codec on TrackInfo
                var trackDict = new Dictionary<string, object>
                {
                    { "title", "晴天" },
                    { "artist", "周杰伦" },
                    { "album", "叶惠美" },
                    { "durationMs", 269000L },
                    { "sourcePackage", "com.netease.cloudmusic" }
                };
                byte[] trackUtf8 = Encoding.UTF8.GetBytes(JsonCodec.Serialize(trackDict));
                List<byte[]> trackChunks = BleProtocol.EncodeChunks(trackUtf8, 1, 20, false);
                var trackReasm = new BleChunkReassembler();
                byte[] decodedTrack = null;
                for (int i = 0; i < trackChunks.Count; i++)
                {
                    decodedTrack = trackReasm.Accept(trackChunks[i]);
                }
                Dictionary<string, object> tr = JsonCodec.Deserialize(Encoding.UTF8.GetString(decodedTrack));
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "track" },
                    { "title", JsonCodec.GetString(tr, "title", "") },
                    { "artist", JsonCodec.GetString(tr, "artist", "") },
                    { "album", JsonCodec.GetString(tr, "album", "") },
                    { "durationMs", JsonCodec.GetLong(tr, "durationMs", 0L) },
                    { "sourcePackage", JsonCodec.GetString(tr, "sourcePackage", "") }
                });

                // Exercise real 16-byte binary PlaybackState encoder + decoder
                _mockStatus = "PLAYING";
                _mockPosMs = 32500L;
                byte[] frame16 = BleProtocol.EncodePlaybackState16(_mockStatus, _mockPosMs, 1.0f, _seq++);
                string st;
                long pMs;
                float rt;
                int s;
                BleProtocol.DecodePlaybackState16(frame16, out st, out pMs, out rt, out s);
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "state" },
                    { "status", st },
                    { "positionMs", pMs },
                    { "rate", rt }
                });
            }
            else if (string.Equals(address, "AA:BB:CC:DD:EE:02", StringComparison.OrdinalIgnoreCase))
            {
                _connectedAddress = "AA:BB:CC:DD:EE:02";
                _connectedName = "Mock iPhone 15";
                _connectedKind = "ios_ams";
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "connected" },
                    { "address", _connectedAddress },
                    { "name", _connectedName },
                    { "kind", _connectedKind },
                    { "mtu", 185 }
                });

                long amsDurMs = BleProtocol.ParseAmsDurationMs("240.0");
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "track" },
                    { "title", "七里香" },
                    { "artist", "周杰伦" },
                    { "album", "七里香" },
                    { "durationMs", amsDurMs },
                    { "sourcePackage", "Apple Music" }
                });

                string st;
                float rt;
                long pMs;
                BleProtocol.ParseAmsPlaybackInfo("1,1.0,15.5", out st, out rt, out pMs);
                _mockStatus = st;
                _mockPosMs = pMs;
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "state" },
                    { "status", st },
                    { "positionMs", pMs },
                    { "rate", rt }
                });
            }
            else
            {
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "connect_failed" },
                    { "address", address },
                    { "message", "Unknown mock BLE device: " + address }
                });
            }
            return Task.FromResult(0);
        }

        public Task DisconnectAsync()
        {
            string prev = _connectedAddress;
            _connectedAddress = "";
            _connectedName = "";
            _connectedKind = "";
            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "disconnected" },
                { "address", prev },
                { "reason", "user_disconnect" }
            });
            return Task.FromResult(0);
        }

        public Task SendRemoteCommandAsync(string command)
        {
            byte opcode;
            bool ok = BleProtocol.EncodeRemoteCommand(command, out opcode) && !string.IsNullOrEmpty(_connectedAddress);
            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "remote_ack" },
                { "command", command },
                { "ok", ok }
            });
            if (ok)
            {
                string upper = command.Trim().ToUpperInvariant();
                if (upper == "PAUSE") _mockStatus = "PAUSED";
                else if (upper == "PLAY") _mockStatus = "PLAYING";
                else if (upper == "TOGGLE_PLAY_PAUSE") _mockStatus = _mockStatus == "PLAYING" ? "PAUSED" : "PLAYING";
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "state" },
                    { "status", _mockStatus },
                    { "positionMs", _mockPosMs },
                    { "rate", _mockStatus == "PLAYING" ? 1.0f : 0.0f }
                });
            }
            return Task.FromResult(0);
        }

        public Task RequestLyricsAsync(string requestId, string trackKey, string title, string artist, long durationMs)
        {
            if (_connectedKind != "android_synclyric")
            {
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "lyric_res" },
                    { "requestId", requestId },
                    { "trackKey", trackKey },
                    { "provider", "none" },
                    { "lrcContent", "" }
                });
                return Task.FromResult(0);
            }

            // Exercise real GZIP compression + MTU 23 chunking + reassembly round-trip
            var payload = new Dictionary<string, object>
            {
                { "requestId", requestId },
                { "trackKey", trackKey },
                { "provider", "netease" },
                { "lrcContent", "[00:05.00]故事的小黄花\n[00:10.00]从出生那年就飘着" },
                { "translatedLrcContent", "[00:05.00]Little yellow flower" }
            };
            byte[] rawUtf8 = Encoding.UTF8.GetBytes(JsonCodec.Serialize(payload));
            List<byte[]> chunks = BleProtocol.EncodeChunks(rawUtf8, 9, 20, true);
            var reasm = new BleChunkReassembler();
            byte[] complete = null;
            for (int i = 0; i < chunks.Count; i++)
            {
                complete = reasm.Accept(chunks[i]);
            }
            Dictionary<string, object> restored = JsonCodec.Deserialize(Encoding.UTF8.GetString(complete));
            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "lyric_res" },
                { "requestId", JsonCodec.GetString(restored, "requestId", requestId) },
                { "trackKey", JsonCodec.GetString(restored, "trackKey", trackKey) },
                { "provider", JsonCodec.GetString(restored, "provider", "netease") },
                { "lrcContent", JsonCodec.GetString(restored, "lrcContent", "") },
                { "translatedLrcContent", restored["translatedLrcContent"] }
            });
            return Task.FromResult(0);
        }

        public Task EmitStatusAsync()
        {
            JsonCodec.Emit(new Dictionary<string, object>
            {
                { "type", "status" },
                { "adapterAvailable", true },
                { "connected", !string.IsNullOrEmpty(_connectedAddress) },
                { "address", _connectedAddress },
                { "name", _connectedName },
                { "kind", _connectedKind },
                { "mtu", 247 },
                { "scanning", false }
            });
            return Task.FromResult(0);
        }

        public void Dispose()
        {
        }
    }
}
