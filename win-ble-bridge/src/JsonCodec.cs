using System;
using System.Collections.Generic;
using System.Web.Script.Serialization;

namespace SyncLyric.BleBridge
{
    internal static class JsonCodec
    {
        private static readonly object WriteLock = new object();

        private static JavaScriptSerializer CreateSerializer()
        {
            var ser = new JavaScriptSerializer();
            ser.MaxJsonLength = 4 * 1024 * 1024;
            return ser;
        }

        public static void Emit(Dictionary<string, object> payload)
        {
            string line = CreateSerializer().Serialize(payload);
            lock (WriteLock)
            {
                Console.Out.WriteLine(line);
                Console.Out.Flush();
            }
        }

        public static string Serialize(Dictionary<string, object> payload)
        {
            return CreateSerializer().Serialize(payload);
        }

        public static Dictionary<string, object> Deserialize(string json)
        {
            if (string.IsNullOrWhiteSpace(json))
            {
                return null;
            }
            return CreateSerializer().Deserialize<Dictionary<string, object>>(json);
        }

        public static string GetString(Dictionary<string, object> dict, string key, string fallback)
        {
            if (dict == null || !dict.ContainsKey(key) || dict[key] == null)
            {
                return fallback;
            }
            return Convert.ToString(dict[key]);
        }

        public static long GetLong(Dictionary<string, object> dict, string key, long fallback)
        {
            if (dict == null || !dict.ContainsKey(key) || dict[key] == null)
            {
                return fallback;
            }
            try
            {
                return Convert.ToInt64(dict[key]);
            }
            catch
            {
                return fallback;
            }
        }

        public static int GetInt(Dictionary<string, object> dict, string key, int fallback)
        {
            if (dict == null || !dict.ContainsKey(key) || dict[key] == null)
            {
                return fallback;
            }
            try
            {
                return Convert.ToInt32(dict[key]);
            }
            catch
            {
                return fallback;
            }
        }
    }
}
