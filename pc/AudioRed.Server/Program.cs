using AudioRed.Server.UI;

namespace AudioRed.Server;

static class Program
{
    [STAThread]
    static int Main(string[] args)
    {
        using var mutex = new Mutex(true, @"Local\AudioRed.Server.SingleInstance", out bool first);
        if (!first)
        {
            MessageBox.Show(L.T("already.running"), "AudioRed", MessageBoxButtons.OK, MessageBoxIcon.Information);
            return 1;
        }

        var settings = AppSettings.Load();
        L.Language = settings.Language;

        ApplicationConfiguration.Initialize();
        Application.SetUnhandledExceptionMode(UnhandledExceptionMode.CatchException);
        Application.ThreadException += (_, e) => LogCrash(e.Exception);
        AppDomain.CurrentDomain.UnhandledException += (_, e) => LogCrash(e.ExceptionObject as Exception);

        bool hidden = args.Any(a => a.Equals("--minimized", StringComparison.OrdinalIgnoreCase));
        var form = new MainForm(settings, hidden);
        if (hidden)
        {
            form.Init();
            Application.Run();
        }
        else Application.Run(form);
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
