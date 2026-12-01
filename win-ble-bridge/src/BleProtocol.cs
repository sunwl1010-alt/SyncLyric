using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Text;

namespace SyncLyric.BleBridge
{
    internal static class BleProtocol
    {
        // Apple Media Service (iOS)
        public static readonly Guid AmsService = new Guid("89D3502B-0F36-433A-8EF4-C502AD55F8DC");
        public static readonly Guid AmsRemoteCommand = new Guid("9B3C81D8-57B1-4A8A-B8DF-0E56F7CA51C2");
        public static readonly Guid AmsEntityUpdate = new Guid("2F7CABCE-808D-411F-9A0C-BB92BA96C102");
        public static readonly Guid AmsEntityAttribute = new Guid("C6B2F38C-23AB-46D8-A6AB-A3A870BBD5D7");

        // SyncLyric Custom BLE GATT Service (Android)
        public static readonly Guid SyncLyricService = new Guid("7A1B0001-594E-434C-5952-494353594E43");
        public static readonly Guid CharTrackInfo = new Guid("7A1B0002-594E-434C-5952-494353594E43");
        public static readonly Guid CharPlaybackState = new Guid("7A1B0003-594E-434C-5952-494353594E43");
        public static readonly Guid CharRemoteCommand = new Guid("7A1B0004-594E-434C-5952-494353594E43");
        public static readonly Guid CharLyricTransfer = new Guid("7A1B0005-594E-434C-5952-494353594E43");

        public const byte OpLyricReq = 0x10;
        public const int ChunkHeaderSize = 6;
        public const byte FlagGzip = 0x01;
        public const int MaxDecompressedBytes = 512 * 1024;
        public const int MaxTotalChunks = 2048;

        public static bool EncodeRemoteCommand(string cmdName, out byte opcode)
        {
            opcode = 0;
            if (string.IsNullOrEmpty(cmdName)) return false;
            switch (cmdName.Trim().ToUpperInvariant())
            {
                case "PLAY": opcode = 0; return true;
                case "PAUSE": opcode = 1; return true;
                case "TOGGLE_PLAY_PAUSE": opcode = 2; return true;
                case "NEXT": opcode = 3; return true;
                case "PREVIOUS": opcode = 4; return true;
                case "VOLUME_UP": opcode = 5; return true;
                case "VOLUME_DOWN": opcode = 6; return true;
                default: return false;
            }
        }

        public static bool DecodePlaybackState16(
            byte[] data,
            out string status,
            out long positionMs,
            out float rate,
            out int seq)
        {
            status = "STOPPED";
            positionMs = 0L;
            rate = 1.0f;
            seq = 0;
            if (data == null || data.Length < 16)
            {
                return false;
            }

            switch (data[0])
            {
                case 0: status = "STOPPED"; break;
                case 1: status = "PLAYING"; break;
                case 2: status = "PAUSED"; break;
                default: return false;
            }

            seq = data[2] | (data[3] << 8);
            positionMs = BitConverter.ToInt64(EnsureLittleEndian(data, 4, 8), 0);
            if (positionMs < 0L) positionMs = 0L;
            rate = BitConverter.ToSingle(EnsureLittleEndian(data, 12, 4), 0);
            if (float.IsNaN(rate) || float.IsInfinity(rate) || rate < 0f)
            {
                rate = 1.0f;
            }
            return true;
        }

        public static byte[] EncodePlaybackState16(string status, long positionMs, float rate, int seq)
        {
            byte[] buf = new byte[16];
            byte statusCode = 0;
            if (string.Equals(status, "PLAYING", StringComparison.OrdinalIgnoreCase)) statusCode = 1;
            else if (string.Equals(status, "PAUSED", StringComparison.OrdinalIgnoreCase)) statusCode = 2;
            buf[0] = statusCode;
            buf[1] = 0;
            buf[2] = (byte)(seq & 0xFF);
            buf[3] = (byte)((seq >> 8) & 0xFF);

            byte[] posBytes = BitConverter.GetBytes(positionMs);
            if (!BitConverter.IsLittleEndian) Array.Reverse(posBytes);
            Buffer.BlockCopy(posBytes, 0, buf, 4, 8);

            byte[] rateBytes = BitConverter.GetBytes(rate);
            if (!BitConverter.IsLittleEndian) Array.Reverse(rateBytes);
            Buffer.BlockCopy(rateBytes, 0, buf, 12, 4);
            return buf;
        }

        private static byte[] EnsureLittleEndian(byte[] src, int offset, int len)
        {
            byte[] copy = new byte[len];
            Buffer.BlockCopy(src, offset, copy, 0, len);
            if (!BitConverter.IsLittleEndian)
            {
                Array.Reverse(copy);
            }
            return copy;
        }

        public static byte[] GzipCompress(byte[] raw)
        {
            using (var ms = new MemoryStream())
            {
                using (var gzip = new GZipStream(ms, CompressionMode.Compress, true))
                {
                    if (raw != null && raw.Length > 0)
                    {
                        gzip.Write(raw, 0, raw.Length);
                    }
                }
                return ms.ToArray();
            }
        }

        public static byte[] GzipDecompress(byte[] compressed, int maxBytes)
        {
            if (compressed == null || compressed.Length == 0 || maxBytes <= 0)
            {
                return null;
            }
            try
            {
                using (var input = new MemoryStream(compressed))
                using (var gzip = new GZipStream(input, CompressionMode.Decompress))
                using (var output = new MemoryStream())
                {
                    byte[] buffer = new byte[4096];
                    int total = 0;
                    while (true)
                    {
                        int read = gzip.Read(buffer, 0, buffer.Length);
                        if (read <= 0) break;
                        total += read;
                        if (total > maxBytes) return null;
                        output.Write(buffer, 0, read);
                    }
                    return output.ToArray();
                }
            }
            catch
            {
                return null;
            }
        }

        public static List<byte[]> EncodeChunks(byte[] rawPayload, byte transferId, int maxChunkSize, bool gzip)
        {
            byte[] data = gzip ? GzipCompress(rawPayload) : (rawPayload ?? new byte[0]);
            byte flags = gzip ? FlagGzip : (byte)0;
            int bodyCap = Math.Max(14, maxChunkSize - ChunkHeaderSize);
            int totalChunks = data.Length == 0 ? 1 : (data.Length + bodyCap - 1) / bodyCap;
            var packets = new List<byte[]>(totalChunks);

            for (int index = 0; index < totalChunks; index++)
            {
                int start = index * bodyCap;
                int len = Math.Min(bodyCap, Math.Max(0, data.Length - start));
                byte[] pkt = new byte[ChunkHeaderSize + len];
                pkt[0] = flags;
                pkt[1] = transferId;
                pkt[2] = (byte)(index & 0xFF);
                pkt[3] = (byte)((index >> 8) & 0xFF);
                pkt[4] = (byte)(totalChunks & 0xFF);
                pkt[5] = (byte)((totalChunks >> 8) & 0xFF);
                if (len > 0)
                {
                    Buffer.BlockCopy(data, start, pkt, ChunkHeaderSize, len);
                }
                packets.Add(pkt);
            }
            return packets;
        }

        public static List<byte[]> EncodeLyricRequestPackets(byte[] rawJsonUtf8, byte transferId, int mtu)
        {
            int maxChunkSize = Math.Max(19, mtu - 4);
            List<byte[]> rawChunks = EncodeChunks(rawJsonUtf8, transferId, maxChunkSize, false);
            var packets = new List<byte[]>(rawChunks.Count);
            for (int i = 0; i < rawChunks.Count; i++)
            {
                byte[] chunk = rawChunks[i];
                byte[] pkt = new byte[1 + chunk.Length];
                pkt[0] = OpLyricReq;
                Buffer.BlockCopy(chunk, 0, pkt, 1, chunk.Length);
                packets.Add(pkt);
            }
            return packets;
        }

        public static bool ParseAmsPlaybackInfo(
            string raw,
            out string status,
            out float rate,
            out long positionMs)
        {
            status = "STOPPED";
            rate = 1.0f;
            positionMs = 0L;
            if (string.IsNullOrWhiteSpace(raw))
            {
                return false;
            }

            string[] parts = raw.Trim().Split(',');
            if (parts.Length == 0) return false;

            int stateCode;
            if (!int.TryParse(parts[0].Trim(), NumberStyles.Integer, CultureInfo.InvariantCulture, out stateCode))
            {
                return false;
            }

            if (stateCode == 0) status = "PAUSED";
            else if (stateCode == 1 || stateCode == 2 || stateCode == 3) status = "PLAYING";
            else status = "STOPPED";

            rate = string.Equals(status, "PLAYING", StringComparison.Ordinal) ? 1.0f : 0.0f;
            if (parts.Length > 1)
            {
                float parsedRate;
                if (float.TryParse(parts[1].Trim(), NumberStyles.Float, CultureInfo.InvariantCulture, out parsedRate) &&
                    !float.IsNaN(parsedRate) && !float.IsInfinity(parsedRate) && parsedRate >= 0f)
                {
                    rate = parsedRate;
                }
            }

            if (parts.Length > 2 && !string.IsNullOrWhiteSpace(parts[2]))
            {
                double elapsedSec;
                if (double.TryParse(parts[2].Trim(), NumberStyles.Float, CultureInfo.InvariantCulture, out elapsedSec) &&
                    !double.IsNaN(elapsedSec) && !double.IsInfinity(elapsedSec) && elapsedSec >= 0.0)
                {
                    positionMs = (long)Math.Round(elapsedSec * 1000.0);
                }
            }

            return true;
        }

        public static long ParseAmsDurationMs(string raw)
        {
            if (string.IsNullOrWhiteSpace(raw)) return 0L;
            double sec;
            if (double.TryParse(raw.Trim(), NumberStyles.Float, CultureInfo.InvariantCulture, out sec) &&
                !double.IsNaN(sec) && !double.IsInfinity(sec) && sec >= 0.0)
            {
                return (long)Math.Round(sec * 1000.0);
            }
            return 0L;
        }

        public static string FormatBluetoothAddress(ulong address)
        {
            byte[] bytes = BitConverter.GetBytes(address);
            if (!BitConverter.IsLittleEndian) Array.Reverse(bytes);
            return string.Format(
                CultureInfo.InvariantCulture,
                "{0:X2}:{1:X2}:{2:X2}:{3:X2}:{4:X2}:{5:X2}",
                bytes[5], bytes[4], bytes[3], bytes[2], bytes[1], bytes[0]
            );
        }

        public static bool TryParseBluetoothAddress(string text, out ulong address)
        {
            address = 0UL;
            if (string.IsNullOrWhiteSpace(text)) return false;
            string hex = text.Replace(":", "").Replace("-", "").Trim();
            return ulong.TryParse(hex, NumberStyles.HexNumber, CultureInfo.InvariantCulture, out address);
        }
    }

    internal sealed class BleChunkReassembler
    {
        private readonly object _lock = new object();
        private bool _hasActive;
        private byte _activeTransferId;
        private int _expectedTotal;
        private byte _activeFlags;
        private byte[][] _chunks;
        private int _receivedCount;

        public void Reset()
        {
            lock (_lock)
            {
                ResetLocked();
            }
        }

        private void ResetLocked()
        {
            _hasActive = false;
            _activeTransferId = 0;
            _expectedTotal = 0;
            _activeFlags = 0;
            _chunks = null;
            _receivedCount = 0;
        }

        public byte[] Accept(byte[] packet)
        {
            if (packet == null || packet.Length < BleProtocol.ChunkHeaderSize)
            {
                return null;
            }

            byte flags = packet[0];
            byte transferId = packet[1];
            int chunkIndex = packet[2] | (packet[3] << 8);
            int totalChunks = packet[4] | (packet[5] << 8);

            if (totalChunks < 1 || totalChunks > BleProtocol.MaxTotalChunks || chunkIndex < 0 || chunkIndex >= totalChunks)
            {
                return null;
            }

            lock (_lock)
            {
                if (!_hasActive || _activeTransferId != transferId || _expectedTotal != totalChunks || _chunks == null)
                {
                    _hasActive = true;
                    _activeTransferId = transferId;
                    _expectedTotal = totalChunks;
                    _activeFlags = flags;
                    _chunks = new byte[totalChunks][];
                    _receivedCount = 0;
                }

                int bodyLen = packet.Length - BleProtocol.ChunkHeaderSize;
                byte[] body = new byte[bodyLen];
                if (bodyLen > 0)
                {
                    Buffer.BlockCopy(packet, BleProtocol.ChunkHeaderSize, body, 0, bodyLen);
                }

                if (_chunks[chunkIndex] == null)
                {
                    _receivedCount++;
                }
                _chunks[chunkIndex] = body;

                if (_receivedCount < _expectedTotal)
                {
                    return null;
                }

                int totalBytes = 0;
                for (int i = 0; i < _expectedTotal; i++)
                {
                    if (_chunks[i] == null) return null;
                    totalBytes += _chunks[i].Length;
                }

                byte[] combined = new byte[totalBytes];
                int offset = 0;
                for (int i = 0; i < _expectedTotal; i++)
                {
                    byte[] part = _chunks[i];
                    Buffer.BlockCopy(part, 0, combined, offset, part.Length);
                    offset += part.Length;
                }

                bool isGzip = (_activeFlags & BleProtocol.FlagGzip) != 0;
                ResetLocked();

                return isGzip
                    ? BleProtocol.GzipDecompress(combined, BleProtocol.MaxDecompressedBytes)
                    : combined;
            }
        }
    }
}
