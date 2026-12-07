using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;

namespace SyncLyric.Setup
{
    internal static class UninstallMain
    {
        [DllImport("user32.dll")]
        private static extern bool SetProcessDPIAware();

        private const string UninstallSubKey = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\SyncLyric";
        private const string RunSubKey = @"Software\Microsoft\Windows\CurrentVersion\Run";

        [STAThread]
        private static int Main(string[] args)
        {
            try { SetProcessDPIAware(); } catch { }
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);

            bool silent = false;
            for (int i = 0; i < args.Length; i++)
            {
                string a = args[i] ?? "";
                if (string.Equals(a, "--silent", StringComparison.OrdinalIgnoreCase) ||
                    string.Equals(a, "/S", StringComparison.OrdinalIgnoreCase))
                {
                    silent = true;
                }
            }

            string installDir = AppDomain.CurrentDomain.BaseDirectory.TrimEnd('\\', '/');
            if (!silent)
            {
                DialogResult confirm = MessageBox.Show(
                    "确定要卸载 SyncLyric 吗？\r\n安装目录：" + installDir + "\r\n（您的本地歌词缓存与软件设置将被保留）",
                    "卸载 SyncLyric",
                    MessageBoxButtons.YesNo,
                    MessageBoxIcon.Question
                );
                if (confirm != DialogResult.Yes)
                {
                    return 0;
                }
            }

            try
            {
                StopRunningProcesses();
                RemoveShortcuts();
                CleanupRegistry(installDir);
                RemoveInstalledFiles(installDir);

                if (!silent)
                {
                    MessageBox.Show(
                        "SyncLyric 已卸载完成。",
                        "卸载 SyncLyric",
                        MessageBoxButtons.OK,
                        MessageBoxIcon.Information
                    );
                }

                ScheduleSelfDelete(installDir);
                return 0;
            }
            catch (Exception ex)
            {
                if (!silent)
                {
                    MessageBox.Show(
                        "卸载过程中出现错误：" + ex.Message,
                        "卸载 SyncLyric",
                        MessageBoxButtons.OK,
                        MessageBoxIcon.Error
                    );
                }
                return 1;
            }
        }

        private static void StopRunningProcesses()
        {
            string[] names = new string[] { "SyncLyric", "win-ble-bridge" };
            for (int n = 0; n < names.Length; n++)
            {
                Process[] procs = Process.GetProcessesByName(names[n]);
                for (int i = 0; i < procs.Length; i++)
                {
                    Process p = procs[i];
                    try
                    {
                        if (!p.HasExited)
                        {
                            p.CloseMainWindow();
                            if (!p.WaitForExit(1500))
                            {
                                p.Kill();
                                p.WaitForExit(2000);
                            }
                        }
                    }
                    catch { }
                    finally
                    {
                        p.Dispose();
                    }
                }
            }
            Thread.Sleep(250);
        }

        private static void RemoveShortcuts()
        {
            string desktopLnk = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory),
                "SyncLyric.lnk"
            );
            try { if (File.Exists(desktopLnk)) File.Delete(desktopLnk); } catch { }

            string startMenuDir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.Programs),
                "SyncLyric"
            );
            try
            {
                string startLnk = Path.Combine(startMenuDir, "SyncLyric.lnk");
                if (File.Exists(startLnk)) File.Delete(startLnk);
                if (Directory.Exists(startMenuDir) &&
                    Directory.GetFileSystemEntries(startMenuDir).Length == 0)
                {
                    Directory.Delete(startMenuDir, false);
                }
            }
            catch { }
        }

        private static void CleanupRegistry(string installDir)
        {
            try
            {
                Registry.CurrentUser.DeleteSubKeyTree(UninstallSubKey, false);
            }
            catch { }

            try
            {
                using (RegistryKey runKey = Registry.CurrentUser.OpenSubKey(RunSubKey, true))
                {
                    if (runKey != null)
                    {
                        object val = runKey.GetValue("SyncLyric");
                        string cmd = val != null ? val.ToString() : "";
                        if (!string.IsNullOrEmpty(cmd) &&
                            cmd.IndexOf(installDir, StringComparison.OrdinalIgnoreCase) >= 0)
                        {
                            runKey.DeleteValue("SyncLyric", false);
                        }
                    }
                }
            }
            catch { }
        }

        private static void RemoveInstalledFiles(string installDir)
        {
            string[] subDirs = new string[] { "app", "runtime" };
            for (int i = 0; i < subDirs.Length; i++)
            {
                string p = Path.Combine(installDir, subDirs[i]);
                if (Directory.Exists(p))
                {
                    Directory.Delete(p, true);
                }
            }

            string[] files = new string[] { "SyncLyric.exe", "SyncLyric.ico" };
            for (int i = 0; i < files.Length; i++)
            {
                string f = Path.Combine(installDir, files[i]);
                if (File.Exists(f))
                {
                    File.Delete(f);
                }
            }
        }

        private static void ScheduleSelfDelete(string installDir)
        {
            string selfExe = Application.ExecutablePath;
            string cmdArgs = "/C ping 127.0.0.1 -n 2 > nul & del /f /q \"" + selfExe +
                "\" & rmdir \"" + installDir + "\" 2>nul";
            ProcessStartInfo psi = new ProcessStartInfo("cmd.exe", cmdArgs);
            psi.CreateNoWindow = true;
            psi.UseShellExecute = false;
            psi.WindowStyle = ProcessWindowStyle.Hidden;
            psi.WorkingDirectory = Path.GetTempPath();
            Process.Start(psi);
        }
    }
}
