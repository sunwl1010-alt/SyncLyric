using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Win32;

namespace SyncLyric.Setup
{
    internal static class SetupMain
    {
        [DllImport("user32.dll")]
        private static extern bool SetProcessDPIAware();

        [STAThread]
        private static int Main(string[] args)
        {
            try { SetProcessDPIAware(); } catch { }
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);

            bool silent = false;
            string cliDir = null;
            bool launchAfter = false;

            for (int i = 0; i < args.Length; i++)
            {
                string arg = args[i] ?? "";
                if (string.Equals(arg, "--silent", StringComparison.OrdinalIgnoreCase) ||
                    string.Equals(arg, "/S", StringComparison.OrdinalIgnoreCase))
                {
                    silent = true;
                }
                else if (string.Equals(arg, "--launch", StringComparison.OrdinalIgnoreCase))
                {
                    launchAfter = true;
                }
                else if (arg.StartsWith("--dir=", StringComparison.OrdinalIgnoreCase))
                {
                    cliDir = arg.Substring("--dir=".Length).Trim('"', ' ');
                }
                else if (string.Equals(arg, "--dir", StringComparison.OrdinalIgnoreCase) && i + 1 < args.Length)
                {
                    cliDir = (args[++i] ?? "").Trim('"', ' ');
                }
            }

            InstallDetection detected = InstallHelper.DetectExistingInstall();
            string initialDir = !string.IsNullOrWhiteSpace(cliDir)
                ? InstallHelper.NormalizePath(cliDir)
                : detected.TargetDir;

            if (silent)
            {
                if (!InstallHelper.IsSafeInstallDir(initialDir))
                {
                    Console.Error.WriteLine("Unsafe install directory: " + initialDir);
                    return 2;
                }
                try
                {
                    InstallHelper.ExecuteInstall(initialDir, CancellationToken.None, null);
                    if (launchAfter)
                    {
                        InstallHelper.LaunchInstalledApp(initialDir);
                    }
                    return 0;
                }
                catch (Exception ex)
                {
                    try
                    {
                        File.WriteAllText(
                            Path.Combine(Path.GetTempPath(), "synclyric-setup-error.log"),
                            DateTime.Now.ToString("s") + " " + ex.ToString()
                        );
                    }
                    catch { }
                    Console.Error.WriteLine("Install failed: " + ex.Message);
                    return 1;
                }
            }

            using (SetupForm form = new SetupForm(detected, initialDir))
            {
                Application.Run(form);
                return form.InstallSucceeded ? 0 : 1;
            }
        }
    }

    internal sealed class InstallDetection
    {
        public bool IsExistingInstall;
        public string ExistingSource;
        public string ExistingVersion;
        public string TargetDir;
    }

    internal sealed class InstallProgress
    {
        public int Percent;
        public string StageText;
        public string DetailText;
    }

    internal sealed class SetupForm : Form
    {
        private readonly Label _titleLabel;
        private readonly Label _subtitleLabel;
        private readonly Label _modeBadgeLabel;
        private readonly TextBox _pathBox;
        private readonly Button _browseButton;
        private readonly ProgressBar _progressBar;
        private readonly Label _statusLabel;
        private readonly Label _detailLabel;
        private readonly CheckBox _launchCheckBox;
        private readonly Button _installButton;
        private readonly Button _cancelButton;

        private readonly InstallDetection _detected;
        private CancellationTokenSource _cts;
        private bool _isInstalling;
        private bool _isCompleted;
        private bool _closeAfterCancel;

        public bool InstallSucceeded { get; private set; }

        public SetupForm(InstallDetection detected, string initialDir)
        {
            _detected = detected;

            Text = "SyncLyric " + SetupMetadata.Version + " 安装程序";
            ClientSize = new Size(560, 330);
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.FromArgb(15, 23, 42);
            ForeColor = Color.FromArgb(241, 245, 249);
            Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Regular);
            try
            {
                Icon selfIcon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
                if (selfIcon != null) Icon = selfIcon;
            }
            catch { }

            _titleLabel = new Label();
            _titleLabel.Text = "SyncLyric " + SetupMetadata.Version;
            _titleLabel.Font = new Font("Microsoft YaHei UI", 16f, FontStyle.Bold);
            _titleLabel.ForeColor = Color.White;
            _titleLabel.Location = new Point(24, 20);
            _titleLabel.Size = new Size(512, 32);

            _subtitleLabel = new Label();
            _subtitleLabel.Text = "桌面悬浮歌词同步端 · 快速免管理员安装（无 Config.Msi 权限弹窗）";
            _subtitleLabel.ForeColor = Color.FromArgb(148, 163, 184);
            _subtitleLabel.Location = new Point(24, 54);
            _subtitleLabel.Size = new Size(512, 22);

            _modeBadgeLabel = new Label();
            _modeBadgeLabel.Location = new Point(24, 84);
            _modeBadgeLabel.Size = new Size(512, 24);
            if (_detected.IsExistingInstall)
            {
                string verInfo = string.IsNullOrWhiteSpace(_detected.ExistingVersion)
                    ? ""
                    : " (当前版本 " + _detected.ExistingVersion + ")";
                _modeBadgeLabel.Text = "已检测到本地安装" + verInfo + "，将自动覆盖到原安装目录：";
                _modeBadgeLabel.ForeColor = Color.FromArgb(56, 189, 248);
            }
            else
            {
                _modeBadgeLabel.Text = "安装目录（支持直接安装到 D:\\SyncLyric 等任意可写目录）：";
                _modeBadgeLabel.ForeColor = Color.FromArgb(203, 213, 225);
            }

            _pathBox = new TextBox();
            _pathBox.Text = initialDir;
            _pathBox.Location = new Point(24, 112);
            _pathBox.Size = new Size(412, 28);
            _pathBox.BackColor = Color.FromArgb(30, 41, 59);
            _pathBox.ForeColor = Color.White;
            _pathBox.BorderStyle = BorderStyle.FixedSingle;

            _browseButton = new Button();
            _browseButton.Text = "更改目录...";
            _browseButton.Location = new Point(444, 111);
            _browseButton.Size = new Size(92, 28);
            _browseButton.FlatStyle = FlatStyle.Flat;
            _browseButton.BackColor = Color.FromArgb(51, 65, 85);
            _browseButton.ForeColor = Color.White;
            _browseButton.FlatAppearance.BorderColor = Color.FromArgb(71, 85, 105);
            _browseButton.Click += OnBrowseClicked;

            _progressBar = new ProgressBar();
            _progressBar.Location = new Point(24, 162);
            _progressBar.Size = new Size(512, 22);
            _progressBar.Minimum = 0;
            _progressBar.Maximum = 1000;
            _progressBar.Value = 0;
            _progressBar.Style = ProgressBarStyle.Continuous;

            _statusLabel = new Label();
            _statusLabel.Text = _detected.IsExistingInstall
                ? "准备就绪：将保留本地设置与歌词缓存，仅更新应用文件"
                : "准备就绪：点击下方按钮开始极速安装";
            _statusLabel.ForeColor = Color.FromArgb(226, 232, 240);
            _statusLabel.Location = new Point(24, 194);
            _statusLabel.Size = new Size(512, 22);

            _detailLabel = new Label();
            _detailLabel.Text = "";
            _detailLabel.ForeColor = Color.FromArgb(148, 163, 184);
            _detailLabel.Location = new Point(24, 218);
            _detailLabel.Size = new Size(512, 20);

            _launchCheckBox = new CheckBox();
            _launchCheckBox.Text = "安装完成后立即启动 SyncLyric";
            _launchCheckBox.Checked = true;
            _launchCheckBox.ForeColor = Color.FromArgb(226, 232, 240);
            _launchCheckBox.Location = new Point(24, 252);
            _launchCheckBox.Size = new Size(260, 24);

            _installButton = new Button();
            _installButton.Text = _detected.IsExistingInstall ? "立即覆盖更新" : "立即安装";
            _installButton.Location = new Point(310, 272);
            _installButton.Size = new Size(130, 36);
            _installButton.FlatStyle = FlatStyle.Flat;
            _installButton.BackColor = Color.FromArgb(14, 165, 233);
            _installButton.ForeColor = Color.White;
            _installButton.Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Bold);
            _installButton.FlatAppearance.BorderSize = 0;
            _installButton.Click += OnInstallClicked;

            _cancelButton = new Button();
            _cancelButton.Text = "取消";
            _cancelButton.Location = new Point(448, 272);
            _cancelButton.Size = new Size(88, 36);
            _cancelButton.FlatStyle = FlatStyle.Flat;
            _cancelButton.BackColor = Color.FromArgb(51, 65, 85);
            _cancelButton.ForeColor = Color.White;
            _cancelButton.FlatAppearance.BorderColor = Color.FromArgb(71, 85, 105);
            _cancelButton.Click += OnCancelClicked;

            Controls.Add(_titleLabel);
            Controls.Add(_subtitleLabel);
            Controls.Add(_modeBadgeLabel);
            Controls.Add(_pathBox);
            Controls.Add(_browseButton);
            Controls.Add(_progressBar);
            Controls.Add(_statusLabel);
            Controls.Add(_detailLabel);
            Controls.Add(_launchCheckBox);
            Controls.Add(_installButton);
            Controls.Add(_cancelButton);

            FormClosing += OnFormClosing;
        }

        private void OnBrowseClicked(object sender, EventArgs e)
        {
            using (FolderBrowserDialog dlg = new FolderBrowserDialog())
            {
                dlg.Description = "选择 SyncLyric 安装目录";
                dlg.ShowNewFolderButton = true;
                if (Directory.Exists(_pathBox.Text))
                {
                    dlg.SelectedPath = _pathBox.Text;
                }
                if (dlg.ShowDialog(this) == DialogResult.OK && !string.IsNullOrWhiteSpace(dlg.SelectedPath))
                {
                    string picked = InstallHelper.NormalizePath(dlg.SelectedPath);
                    if (!InstallHelper.EndsWithAppFolder(picked) &&
                        !File.Exists(Path.Combine(picked, "SyncLyric.exe")))
                    {
                        picked = Path.Combine(picked, "SyncLyric");
                    }
                    _pathBox.Text = picked;
                }
            }
        }

        private async void OnInstallClicked(object sender, EventArgs e)
        {
            if (_isCompleted)
            {
                if (_launchCheckBox.Checked)
                {
                    InstallHelper.LaunchInstalledApp(_pathBox.Text.Trim());
                }
                Close();
                return;
            }
            if (_isInstalling)
            {
                return;
            }

            string targetDir = InstallHelper.NormalizePath(_pathBox.Text);
            if (!InstallHelper.IsSafeInstallDir(targetDir))
            {
                MessageBox.Show(
                    this,
                    "请不要直接安装到磁盘根目录或系统目录（例如 D:\\ 或 C:\\Windows）。\r\n建议路径：D:\\SyncLyric",
                    "无效的安装目录",
                    MessageBoxButtons.OK,
                    MessageBoxIcon.Warning
                );
                return;
            }

            _pathBox.Text = targetDir;
            _isInstalling = true;
            _pathBox.Enabled = false;
            _browseButton.Enabled = false;
            _installButton.Enabled = false;
            _cancelButton.Text = "取消安装";
            _cts = new CancellationTokenSource();

            Action<InstallProgress> report = delegate(InstallProgress p)
            {
                if (IsDisposed) return;
                BeginInvoke((MethodInvoker)delegate
                {
                    if (IsDisposed) return;
                    int barVal = Math.Max(0, Math.Min(1000, p.Percent * 10));
                    _progressBar.Value = barVal;
                    _statusLabel.Text = p.StageText;
                    _detailLabel.Text = p.DetailText ?? "";
                });
            };

            try
            {
                await Task.Run(delegate
                {
                    InstallHelper.ExecuteInstall(targetDir, _cts.Token, report);
                });

                InstallSucceeded = true;
                _isInstalling = false;
                _isCompleted = true;
                _progressBar.Value = 1000;
                _statusLabel.Text = "安装完成！已写入桌面与开始菜单快捷方式。";
                _detailLabel.Text = "安装位置：" + targetDir;
                _installButton.Text = _launchCheckBox.Checked ? "启动 SyncLyric" : "完成";
                _installButton.Enabled = true;
                _cancelButton.Text = "关闭";
                _cancelButton.Enabled = true;

                if (_launchCheckBox.Checked)
                {
                    InstallHelper.LaunchInstalledApp(targetDir);
                    Close();
                }
            }
            catch (OperationCanceledException)
            {
                _isInstalling = false;
                _progressBar.Value = 0;
                _statusLabel.Text = "安装已取消。";
                _detailLabel.Text = "";
                _pathBox.Enabled = true;
                _browseButton.Enabled = true;
                _installButton.Enabled = true;
                _cancelButton.Text = "关闭";
                _cancelButton.Enabled = true;
                if (_closeAfterCancel)
                {
                    Close();
                }
            }
            catch (Exception ex)
            {
                _isInstalling = false;
                _statusLabel.Text = "安装失败：" + ex.Message;
                _detailLabel.Text = "";
                _pathBox.Enabled = true;
                _browseButton.Enabled = true;
                _installButton.Enabled = true;
                _cancelButton.Text = "关闭";
                _cancelButton.Enabled = true;
                MessageBox.Show(
                    this,
                    "安装过程中遇到错误：\r\n" + ex.Message + "\r\n\r\n如果目标文件正被占用，请先退出 SyncLyric 后重试。",
                    "SyncLyric 安装失败",
                    MessageBoxButtons.OK,
                    MessageBoxIcon.Error
                );
            }
            finally
            {
                if (_cts != null)
                {
                    _cts.Dispose();
                    _cts = null;
                }
            }
        }

        private void OnCancelClicked(object sender, EventArgs e)
        {
            if (_isInstalling && _cts != null)
            {
                _cancelButton.Enabled = false;
                _statusLabel.Text = "正在取消安装...";
                _cts.Cancel();
            }
            else
            {
                Close();
            }
        }

        private void OnFormClosing(object sender, FormClosingEventArgs e)
        {
            if (_isInstalling && _cts != null)
            {
                _closeAfterCancel = true;
                if (!_cts.IsCancellationRequested)
                {
                    _cancelButton.Enabled = false;
                    _statusLabel.Text = "正在取消安装...";
                    _cts.Cancel();
                }
                e.Cancel = true;
            }
        }
    }

    internal static class InstallHelper
    {
        private const string UninstallKeyPath = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\SyncLyric";
        private const string RunKeyPath = @"Software\Microsoft\Windows\CurrentVersion\Run";
        private const string ResourceName = "SyncLyricPayload.zip";

        public static string NormalizePath(string path)
        {
            if (string.IsNullOrWhiteSpace(path)) return "";
            try
            {
                string full = Path.GetFullPath(path.Trim().Trim('"'));
                string root = Path.GetPathRoot(full);
                if (!string.Equals(full, root, StringComparison.OrdinalIgnoreCase))
                {
                    full = full.TrimEnd('\\', '/');
                }
                return full;
            }
            catch
            {
                return path.Trim();
            }
        }

        public static bool EndsWithAppFolder(string path)
        {
            string name = Path.GetFileName(path.TrimEnd('\\', '/'));
            return string.Equals(name, "SyncLyric", StringComparison.OrdinalIgnoreCase);
        }

        public static bool IsSafeInstallDir(string path)
        {
            if (string.IsNullOrWhiteSpace(path)) return false;
            string full;
            try { full = NormalizePath(path); } catch { return false; }

            string root = NormalizePath(Path.GetPathRoot(full));
            if (string.Equals(full, root, StringComparison.OrdinalIgnoreCase)) return false;

            string winDir = NormalizePath(Environment.GetFolderPath(Environment.SpecialFolder.Windows));
            if (full.StartsWith(winDir, StringComparison.OrdinalIgnoreCase)) return false;

            return true;
        }

        public static InstallDetection DetectExistingInstall()
        {
            // 1. Check our Uninstall registry entry
            try
            {
                using (RegistryKey key = Registry.CurrentUser.OpenSubKey(UninstallKeyPath, false))
                {
                    if (key != null)
                    {
                        string loc = NormalizePath(key.GetValue("InstallLocation") as string);
                        string ver = key.GetValue("DisplayVersion") as string ?? "";
                        if (!string.IsNullOrEmpty(loc) && IsSafeInstallDir(loc) &&
                            (File.Exists(Path.Combine(loc, "SyncLyric.exe")) || Directory.Exists(loc)))
                        {
                            return new InstallDetection
                            {
                                IsExistingInstall = true,
                                ExistingSource = "UninstallRegistry",
                                ExistingVersion = ver,
                                TargetDir = loc
                            };
                        }
                    }
                }
            }
            catch { }

            // 2. Check HKCU Run autostart command
            try
            {
                using (RegistryKey key = Registry.CurrentUser.OpenSubKey(RunKeyPath, false))
                {
                    if (key != null)
                    {
                        string cmd = key.GetValue("SyncLyric") as string ?? "";
                        string exePath = ExtractExePathFromCommand(cmd);
                        if (!string.IsNullOrEmpty(exePath) && File.Exists(exePath))
                        {
                            string dir = NormalizePath(Path.GetDirectoryName(exePath));
                            if (IsSafeInstallDir(dir))
                            {
                                return new InstallDetection
                                {
                                    IsExistingInstall = true,
                                    ExistingSource = "AutoStartRun",
                                    ExistingVersion = ReadExeVersion(exePath),
                                    TargetDir = dir
                                };
                            }
                        }
                    }
                }
            }
            catch { }

            // 3. Check existing Uninstall keys by DisplayName (e.g. legacy MSI install)
            string[] uninstallRoots = new string[]
            {
                @"Software\Microsoft\Windows\CurrentVersion\Uninstall"
            };
            for (int r = 0; r < uninstallRoots.Length; r++)
            {
                RegistryKey[] hives = new RegistryKey[] { Registry.CurrentUser, Registry.LocalMachine };
                for (int h = 0; h < hives.Length; h++)
                {
                    try
                    {
                        using (RegistryKey parent = hives[h].OpenSubKey(uninstallRoots[r], false))
                        {
                            if (parent == null) continue;
                            string[] subNames = parent.GetSubKeyNames();
                            for (int i = 0; i < subNames.Length; i++)
                            {
                                using (RegistryKey sub = parent.OpenSubKey(subNames[i], false))
                                {
                                    if (sub == null) continue;
                                    string dn = sub.GetValue("DisplayName") as string ?? "";
                                    if (!string.Equals(dn, "SyncLyric", StringComparison.OrdinalIgnoreCase)) continue;
                                    string loc = NormalizePath(sub.GetValue("InstallLocation") as string);
                                    if (!string.IsNullOrEmpty(loc) && IsSafeInstallDir(loc) &&
                                        File.Exists(Path.Combine(loc, "SyncLyric.exe")))
                                    {
                                        return new InstallDetection
                                        {
                                            IsExistingInstall = true,
                                            ExistingSource = "LegacyUninstall",
                                            ExistingVersion = sub.GetValue("DisplayVersion") as string ?? "",
                                            TargetDir = loc
                                        };
                                    }
                                }
                            }
                        }
                    }
                    catch { }
                }
            }

            // 4. Check existing Desktop / Start Menu shortcuts (handles install-desktop.ps1 installs)
            string[] shortcutPaths = new string[]
            {
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), "SyncLyric.lnk"),
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "SyncLyric", "SyncLyric.lnk")
            };
            for (int i = 0; i < shortcutPaths.Length; i++)
            {
                string targetExe = ReadShortcutTarget(shortcutPaths[i]);
                if (!string.IsNullOrEmpty(targetExe) && File.Exists(targetExe))
                {
                    string dir = NormalizePath(Path.GetDirectoryName(targetExe));
                    if (IsSafeInstallDir(dir))
                    {
                        return new InstallDetection
                        {
                            IsExistingInstall = true,
                            ExistingSource = "Shortcut",
                            ExistingVersion = ReadExeVersion(targetExe),
                            TargetDir = dir
                        };
                    }
                }
            }

            // 5. Check known standard locations
            string localSync = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "SyncLyric"
            );
            string[] candidates = new string[]
            {
                @"D:\SyncLyric",
                localSync,
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Programs", "SyncLyric")
            };
            for (int i = 0; i < candidates.Length; i++)
            {
                string exe = Path.Combine(candidates[i], "SyncLyric.exe");
                if (File.Exists(exe))
                {
                    return new InstallDetection
                    {
                        IsExistingInstall = true,
                        ExistingSource = "ExistingDirectory",
                        ExistingVersion = ReadExeVersion(exe),
                        TargetDir = NormalizePath(candidates[i])
                    };
                }
            }

            // Default fresh install path (writable without UAC, or D:\SyncLyric if user prefers)
            return new InstallDetection
            {
                IsExistingInstall = false,
                ExistingSource = "",
                ExistingVersion = "",
                TargetDir = localSync
            };
        }

        public static void ExecuteInstall(
            string targetDir,
            CancellationToken ct,
            Action<InstallProgress> progress)
        {
            Action<int, string, string> emit = delegate(int pct, string stage, string detail)
            {
                if (progress != null)
                {
                    progress(new InstallProgress
                    {
                        Percent = pct,
                        StageText = stage,
                        DetailText = detail
                    });
                }
            };

            ct.ThrowIfCancellationRequested();
            emit(2, "正在检查并停止运行中的 SyncLyric 进程...", "");
            StopRunningProcesses();

            ct.ThrowIfCancellationRequested();
            emit(6, "正在准备安装目录...", targetDir);
            Directory.CreateDirectory(targetDir);

            // Only clean managed runtime/app folders so any user-placed files are untouched
            string[] managedDirs = new string[] { "app", "runtime" };
            for (int i = 0; i < managedDirs.Length; i++)
            {
                ct.ThrowIfCancellationRequested();
                string dirPath = Path.Combine(targetDir, managedDirs[i]);
                DeleteDirectoryWithRetry(dirPath, ct);
            }

            emit(10, "正在读取安装包内容...", "");

            using (Stream resStream = Assembly.GetExecutingAssembly().GetManifestResourceStream(ResourceName))
            {
                if (resStream == null)
                {
                    throw new InvalidOperationException("安装包内缺少资源：" + ResourceName);
                }

                using (ZipArchive archive = new ZipArchive(resStream, ZipArchiveMode.Read))
                {
                    long totalBytes = 0L;
                    int totalFiles = 0;
                    for (int i = 0; i < archive.Entries.Count; i++)
                    {
                        ZipArchiveEntry e = archive.Entries[i];
                        if (!string.IsNullOrEmpty(e.Name))
                        {
                            totalFiles++;
                            totalBytes += Math.Max(1L, e.Length);
                        }
                    }
                    if (totalBytes <= 0L) totalBytes = 1L;
                    if (totalFiles <= 0) totalFiles = 1;

                    string fullRoot = Path.GetFullPath(targetDir).TrimEnd('\\', '/') + Path.DirectorySeparatorChar;
                    long doneBytes = 0L;
                    int doneFiles = 0;
                    long lastUiTick = 0L;
                    byte[] buffer = new byte[65536];

                    for (int i = 0; i < archive.Entries.Count; i++)
                    {
                        ct.ThrowIfCancellationRequested();
                        ZipArchiveEntry entry = archive.Entries[i];
                        string relPath = entry.FullName.Replace('/', Path.DirectorySeparatorChar);
                        string destPath = Path.GetFullPath(Path.Combine(targetDir, relPath));

                        if (!destPath.StartsWith(fullRoot, StringComparison.OrdinalIgnoreCase))
                        {
                            throw new InvalidDataException("检测到不安全的压缩路径：" + entry.FullName);
                        }

                        if (string.IsNullOrEmpty(entry.Name))
                        {
                            Directory.CreateDirectory(destPath);
                            continue;
                        }

                        string parentDir = Path.GetDirectoryName(destPath);
                        if (!string.IsNullOrEmpty(parentDir))
                        {
                            Directory.CreateDirectory(parentDir);
                        }

                        using (Stream src = entry.Open())
                        using (FileStream dst = OpenFileWithRetry(destPath, ct))
                        {
                            int read;
                            while ((read = src.Read(buffer, 0, buffer.Length)) > 0)
                            {
                                ct.ThrowIfCancellationRequested();
                                dst.Write(buffer, 0, read);
                                doneBytes += read;
                                long nowTick = Environment.TickCount & 0x7FFFFFFF;
                                if (nowTick - lastUiTick >= 45)
                                {
                                    lastUiTick = nowTick;
                                    int pct = 10 + (int)(82.0 * Math.Min(doneBytes, totalBytes) / totalBytes);
                                    emit(pct,
                                        "正在安装文件... " + pct + "%",
                                        string.Format("{0} / {1} ({2})", doneFiles + 1, totalFiles, entry.Name));
                                }
                            }
                        }

                        if (entry.Length == 0) doneBytes += 1L;
                        doneFiles++;
                    }
                }
            }

            ct.ThrowIfCancellationRequested();
            emit(94, "正在创建桌面与开始菜单快捷方式...", "");
            string exePath = Path.Combine(targetDir, "SyncLyric.exe");
            CreateShortcuts(targetDir, exePath);

            emit(98, "正在注册应用信息...", "");
            WriteUninstallRegistration(targetDir, exePath);

            emit(100, "安装完成！", targetDir);
        }

        public static void LaunchInstalledApp(string targetDir)
        {
            try
            {
                string exePath = Path.Combine(targetDir, "SyncLyric.exe");
                if (File.Exists(exePath))
                {
                    ProcessStartInfo psi = new ProcessStartInfo(exePath);
                    psi.WorkingDirectory = targetDir;
                    psi.UseShellExecute = true;
                    Process.Start(psi);
                }
            }
            catch { }
        }

        private static void DeleteDirectoryWithRetry(string dirPath, CancellationToken ct)
        {
            if (!Directory.Exists(dirPath)) return;
            for (int attempt = 0; attempt < 10; attempt++)
            {
                ct.ThrowIfCancellationRequested();
                try
                {
                    Directory.Delete(dirPath, true);
                    return;
                }
                catch (Exception ex)
                {
                    if (attempt >= 9 || (!(ex is IOException) && !(ex is UnauthorizedAccessException)))
                    {
                        throw;
                    }
                    Thread.Sleep(250);
                }
            }
        }

        private static FileStream OpenFileWithRetry(string destPath, CancellationToken ct)
        {
            for (int attempt = 0; attempt < 8; attempt++)
            {
                ct.ThrowIfCancellationRequested();
                try
                {
                    return new FileStream(destPath, FileMode.Create, FileAccess.Write, FileShare.None, 65536);
                }
                catch (Exception ex)
                {
                    if (attempt >= 7 || (!(ex is IOException) && !(ex is UnauthorizedAccessException)))
                    {
                        throw;
                    }
                    Thread.Sleep(200);
                }
            }
            return new FileStream(destPath, FileMode.Create, FileAccess.Write, FileShare.None, 65536);
        }

        private static void StopRunningProcesses()
        {
            string[] names = new string[] { "win-ble-bridge", "SyncLyric" };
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
                            p.Kill();
                            p.WaitForExit(3000);
                        }
                    }
                    catch { }
                    finally
                    {
                        p.Dispose();
                    }
                }
            }
            Thread.Sleep(400);
        }

        private static void CreateShortcuts(string targetDir, string exePath)
        {
            string desktopLnk = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory),
                "SyncLyric.lnk"
            );
            CreateShortcut(desktopLnk, exePath, targetDir, "SyncLyric Desktop");

            string startMenuDir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.Programs),
                "SyncLyric"
            );
            Directory.CreateDirectory(startMenuDir);
            string startLnk = Path.Combine(startMenuDir, "SyncLyric.lnk");
            CreateShortcut(startLnk, exePath, targetDir, "SyncLyric Desktop");
        }

        private static void CreateShortcut(string lnkPath, string targetPath, string workingDir, string description)
        {
            Type shellType = Type.GetTypeFromProgID("WScript.Shell");
            if (shellType == null) return;
            object shell = null;
            object shortcut = null;
            try
            {
                shell = Activator.CreateInstance(shellType);
                shortcut = shellType.InvokeMember(
                    "CreateShortcut",
                    BindingFlags.InvokeMethod,
                    null,
                    shell,
                    new object[] { lnkPath }
                );
                Type scType = shortcut.GetType();
                scType.InvokeMember("TargetPath", BindingFlags.SetProperty, null, shortcut, new object[] { targetPath });
                scType.InvokeMember("WorkingDirectory", BindingFlags.SetProperty, null, shortcut, new object[] { workingDir });
                scType.InvokeMember("IconLocation", BindingFlags.SetProperty, null, shortcut, new object[] { targetPath + ",0" });
                scType.InvokeMember("Description", BindingFlags.SetProperty, null, shortcut, new object[] { description });
                scType.InvokeMember("Save", BindingFlags.InvokeMethod, null, shortcut, null);
            }
            finally
            {
                if (shortcut != null && Marshal.IsComObject(shortcut)) Marshal.ReleaseComObject(shortcut);
                if (shell != null && Marshal.IsComObject(shell)) Marshal.ReleaseComObject(shell);
            }
        }

        private static string ReadShortcutTarget(string lnkPath)
        {
            if (!File.Exists(lnkPath)) return "";
            Type shellType = Type.GetTypeFromProgID("WScript.Shell");
            if (shellType == null) return "";
            object shell = null;
            object shortcut = null;
            try
            {
                shell = Activator.CreateInstance(shellType);
                shortcut = shellType.InvokeMember(
                    "CreateShortcut",
                    BindingFlags.InvokeMethod,
                    null,
                    shell,
                    new object[] { lnkPath }
                );
                object target = shortcut.GetType().InvokeMember(
                    "TargetPath",
                    BindingFlags.GetProperty,
                    null,
                    shortcut,
                    null
                );
                return target != null ? target.ToString() : "";
            }
            catch
            {
                return "";
            }
            finally
            {
                if (shortcut != null && Marshal.IsComObject(shortcut)) Marshal.ReleaseComObject(shortcut);
                if (shell != null && Marshal.IsComObject(shell)) Marshal.ReleaseComObject(shell);
            }
        }

        private static string ExtractExePathFromCommand(string cmd)
        {
            if (string.IsNullOrWhiteSpace(cmd)) return "";
            string trimmed = cmd.Trim();
            if (trimmed.StartsWith("\"", StringComparison.Ordinal))
            {
                int endQuote = trimmed.IndexOf('"', 1);
                if (endQuote > 1) return trimmed.Substring(1, endQuote - 1);
            }
            int exeIdx = trimmed.IndexOf(".exe", StringComparison.OrdinalIgnoreCase);
            if (exeIdx > 0) return trimmed.Substring(0, exeIdx + 4);
            return "";
        }

        private static string ReadExeVersion(string exePath)
        {
            try
            {
                FileVersionInfo fvi = FileVersionInfo.GetVersionInfo(exePath);
                return fvi != null ? (fvi.ProductVersion ?? fvi.FileVersion ?? "") : "";
            }
            catch
            {
                return "";
            }
        }

        private static void WriteUninstallRegistration(string targetDir, string exePath)
        {
            string uninstallExe = Path.Combine(targetDir, "Uninstall-SyncLyric.exe");
            using (RegistryKey key = Registry.CurrentUser.CreateSubKey(UninstallKeyPath))
            {
                if (key == null) return;
                key.SetValue("DisplayName", "SyncLyric");
                key.SetValue("DisplayVersion", SetupMetadata.Version);
                key.SetValue("Publisher", "SyncLyric");
                key.SetValue("InstallLocation", targetDir);
                key.SetValue("DisplayIcon", exePath);
                key.SetValue("UninstallString", "\"" + uninstallExe + "\"");
                key.SetValue("QuietUninstallString", "\"" + uninstallExe + "\" --silent");
                key.SetValue("NoModify", 1, RegistryValueKind.DWord);
                key.SetValue("NoRepair", 1, RegistryValueKind.DWord);
            }

            // Update autostart Run key path if user previously enabled autostart
            try
            {
                using (RegistryKey runKey = Registry.CurrentUser.OpenSubKey(RunKeyPath, true))
                {
                    if (runKey != null && runKey.GetValue("SyncLyric") != null)
                    {
                        runKey.SetValue("SyncLyric", "\"" + exePath + "\" --background");
                    }
                }
            }
            catch { }
        }
    }
}
