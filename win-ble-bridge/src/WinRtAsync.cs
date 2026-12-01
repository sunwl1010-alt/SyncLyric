using System;
using System.Threading.Tasks;
using Windows.Foundation;
using Windows.Storage.Streams;

namespace SyncLyric.BleBridge
{
    internal static class WinRtAsync
    {
        public static Task<T> Await<T>(IAsyncOperation<T> operation)
        {
            var tcs = new TaskCompletionSource<T>();
            if (operation == null)
            {
                tcs.TrySetResult(default(T));
                return tcs.Task;
            }

            operation.Completed = delegate(IAsyncOperation<T> info, AsyncStatus status)
            {
                if (status == AsyncStatus.Completed)
                {
                    try
                    {
                        tcs.TrySetResult(info.GetResults());
                    }
                    catch (Exception ex)
                    {
                        tcs.TrySetException(ex);
                    }
                }
                else if (status == AsyncStatus.Canceled)
                {
                    tcs.TrySetCanceled();
                }
                else
                {
                    tcs.TrySetException(info.ErrorCode ?? new Exception("WinRT async operation failed: " + status));
                }
            };
            return tcs.Task;
        }

        public static Task AwaitAction(IAsyncAction action)
        {
            var tcs = new TaskCompletionSource<bool>();
            if (action == null)
            {
                tcs.TrySetResult(true);
                return tcs.Task;
            }

            action.Completed = delegate(IAsyncAction info, AsyncStatus status)
            {
                if (status == AsyncStatus.Completed)
                {
                    try
                    {
                        info.GetResults();
                        tcs.TrySetResult(true);
                    }
                    catch (Exception ex)
                    {
                        tcs.TrySetException(ex);
                    }
                }
                else if (status == AsyncStatus.Canceled)
                {
                    tcs.TrySetCanceled();
                }
                else
                {
                    tcs.TrySetException(info.ErrorCode ?? new Exception("WinRT async action failed: " + status));
                }
            };
            return tcs.Task;
        }

        public static IBuffer ToBuffer(byte[] data)
        {
            var writer = new DataWriter();
            if (data != null && data.Length > 0)
            {
                writer.WriteBytes(data);
            }
            return writer.DetachBuffer();
        }

        public static byte[] FromBuffer(IBuffer buffer)
        {
            if (buffer == null || buffer.Length == 0)
            {
                return new byte[0];
            }
            var reader = DataReader.FromBuffer(buffer);
            byte[] bytes = new byte[reader.UnconsumedBufferLength];
            reader.ReadBytes(bytes);
            return bytes;
        }
    }
}
