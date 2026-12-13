using System.IO;
using System.Windows;
using SoundTether.Server.UI;

namespace SoundTether.Server;

static class Program
{
    [STAThread]
    static int Main(string[] args)
    {
        using var mutex = new Mutex(true, @"Local\SoundTether.Server.SingleInstance", out bool first);
        var settings = AppSettings.Load();
        L.Language = settings.Language;

        var app = new Application { ShutdownMode = ShutdownMode.OnExplicitShutdown };
        app.Resources.MergedDictionaries.Add(new ResourceDictionary
        {
            Source = new Uri("pack://application:,,,/SoundTether;component/UI/Theme.xaml"),
        });
        app.DispatcherUnhandledException += (_, e) => { LogCrash(e.Exception); e.Handled = true; };
        AppDomain.CurrentDomain.UnhandledException += (_, e) => LogCrash(e.ExceptionObject as Exception);

        // Сигнал «покажи окно»: повторный запуск exe открывает уже запущенную копию (обычно она свёрнута в трей).
        using var showSignal = new EventWaitHandle(false, EventResetMode.AutoReset, @"Local\SoundTether.Server.Show");
        if (!first)
        {
            showSignal.Set();
            return 1;
        }

        bool hidden = args.Any(a => a.Equals("--minimized", StringComparison.OrdinalIgnoreCase));
        MainWindow window;
        try { window = new MainWindow(settings, hidden); }
        catch (Exception ex)
        {
            LogCrash(ex);
            System.Windows.MessageBox.Show(L.T("err.startup") + "\n\n" + ex.Message + "\n\n" + Path.Combine(AppSettings.Dir, "error.log"), "SoundTether",
                MessageBoxButton.OK, MessageBoxImage.Error);
            return 2;
        }
        app.SessionEnding += (_, _) => window.OnSessionEnding();
        new Thread(() =>
        {
            try
            {
                while (showSignal.WaitOne())
                    window.Dispatcher.BeginInvoke(window.ShowFromTray);
            }
            catch (ObjectDisposedException) { } // программа завершается
        }) { IsBackground = true, Name = "SoundTether show signal" }.Start();
        if (hidden) window.Init();
        else window.Show();
        app.Run();
        return 0;
    }

    static void LogCrash(Exception? ex)
    {
        try
        {
            Directory.CreateDirectory(AppSettings.Dir);
            File.AppendAllText(Path.Combine(AppSettings.Dir, "error.log"), $"[{DateTime.Now:O}] {ex}\n\n");
        }
        catch { }
    }
}
