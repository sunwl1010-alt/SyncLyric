using System;
using System.Collections.Generic;
using System.Text;
using System.Threading.Tasks;

namespace SyncLyric.BleBridge
{
    internal static class Program
    {
        public static int Main(string[] args)
        {
            Console.InputEncoding = new UTF8Encoding(false);
            Console.OutputEncoding = new UTF8Encoding(false);

            bool mockMode = false;
            bool checkAdapterOnly = false;
            if (args != null)
            {
                for (int i = 0; i < args.Length; i++)
                {
                    string a = args[i];
                    if (string.Equals(a, "--mock", StringComparison.OrdinalIgnoreCase))
                    {
                        mockMode = true;
                    }
                    else if (string.Equals(a, "--check-adapter", StringComparison.OrdinalIgnoreCase))
                    {
                        checkAdapterOnly = true;
                    }
                }
            }

            IBleEngine engine = mockMode ? (IBleEngine)new MockBleEngine() : new WinRtBleEngine();
            try
            {
                RunLoopAsync(engine, checkAdapterOnly).GetAwaiter().GetResult();
                return 0;
            }
            catch (Exception ex)
            {
                JsonCodec.Emit(new Dictionary<string, object>
                {
                    { "type", "error" },
                    { "message", ex.Message }
                });
                return 1;
            }
            finally
            {
                engine.Dispose();
            }
        }

        private static async Task RunLoopAsync(IBleEngine engine, bool checkAdapterOnly)
        {
            await engine.InitializeAsync();
            if (checkAdapterOnly)
            {
                return;
            }

            while (true)
            {
                string line = Console.In.ReadLine();
                if (line == null)
                {
                    break;
                }
                if (string.IsNullOrWhiteSpace(line))
                {
                    continue;
                }

                Dictionary<string, object> msg;
                try
                {
                    msg = JsonCodec.Deserialize(line);
                }
                catch (Exception ex)
                {
                    JsonCodec.Emit(new Dictionary<string, object>
                    {
                        { "type", "error" },
                        { "message", "Invalid JSON command: " + ex.Message }
                    });
                    continue;
                }

                string cmd = JsonCodec.GetString(msg, "cmd", "").Trim().ToLowerInvariant();
                if (cmd == "shutdown")
                {
                    break;
                }
                else if (cmd == "ping")
                {
                    JsonCodec.Emit(new Dictionary<string, object> { { "type", "pong" } });
                }
                else if (cmd == "scan")
                {
                    await engine.StartScanAsync();
                }
                else if (cmd == "stop_scan")
                {
                    await engine.StopScanAsync();
                }
                else if (cmd == "connect")
                {
                    string addr = JsonCodec.GetString(msg, "address", "");
                    await engine.ConnectAsync(addr);
                }
                else if (cmd == "disconnect")
                {
                    await engine.DisconnectAsync();
                }
                else if (cmd == "remote")
                {
                    string remoteCmd = JsonCodec.GetString(msg, "command", "");
                    await engine.SendRemoteCommandAsync(remoteCmd);
                }
                else if (cmd == "lyric_req")
                {
                    string reqId = JsonCodec.GetString(msg, "requestId", "");
                    string trackKey = JsonCodec.GetString(msg, "trackKey", "");
                    string title = JsonCodec.GetString(msg, "title", "");
                    string artist = JsonCodec.GetString(msg, "artist", "");
                    long durationMs = JsonCodec.GetLong(msg, "durationMs", 0L);
                    await engine.RequestLyricsAsync(reqId, trackKey, title, artist, durationMs);
                }
                else if (cmd == "status")
                {
                    await engine.EmitStatusAsync();
                }
                else
                {
                    JsonCodec.Emit(new Dictionary<string, object>
                    {
                        { "type", "error" },
                        { "message", "Unknown command: " + cmd }
                    });
                }
            }
        }
    }
}
