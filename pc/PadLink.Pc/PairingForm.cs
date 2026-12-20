using PadLink.Pc.Net;

namespace PadLink.Pc;

/// <summary>Small always-on-top window showing the 6-digit pairing code.</summary>
internal sealed class PairingForm : Form
{
    private readonly PairingPrompt _prompt;

    public PairingForm(PairingPrompt prompt)
    {
        _prompt = prompt;

        Text = "PadLink — Pair a phone";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        MinimizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        TopMost = true;
        Font = new Font("Segoe UI", 10F);
        BackColor = Color.White;
        // Size to the text, whatever the screen's scaling: fixed sizes cut the code off on
        // scaled-up screens (TVs, 4K monitors).
        AutoScaleMode = AutoScaleMode.None;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        int px(int dp) => (int)Math.Round(dp * DeviceDpi / 96.0);
        int width = px(380);

        var layout = new TableLayoutPanel
        {
            ColumnCount = 1,
            AutoSize = true,
            AutoSizeMode = AutoSizeMode.GrowAndShrink,
            Padding = new Padding(px(20), px(16), px(20), px(16)),
            Location = Point.Empty,
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));

        Label Line(string text, Font? font = null, Color? color = null, int gap = 8) => new()
        {
            Text = text,
            Font = font ?? Font,
            ForeColor = color ?? ForeColor,
            AutoSize = true,
            MaximumSize = new Size(width, 0),
            MinimumSize = new Size(width, 0),
            TextAlign = ContentAlignment.MiddleCenter,
            Anchor = AnchorStyles.None,
            Margin = new Padding(0, 0, 0, px(gap)),
        };

        var heading = Line($"“{prompt.PhoneName}” wants to pair with this PC.");
        var code = Line($"{prompt.Code[..3]} {prompt.Code[3..]}", new Font("Segoe UI Semibold", 34F), Color.FromArgb(34, 120, 70));
        code.Name = "Code";
        var hint = Line("Type this code on your phone.\nOnly pair phones you own:\na paired phone can control this PC.", color: Color.DimGray, gap: 14);

        var cancel = new Button
        {
            Text = "Cancel",
            AutoSize = true,
            MinimumSize = new Size(px(100), px(32)),
            Anchor = AnchorStyles.None,
            DialogResult = DialogResult.Cancel,
        };
        CancelButton = cancel;

        layout.Controls.Add(heading);
        layout.Controls.Add(code);
        layout.Controls.Add(hint);
        layout.Controls.Add(cancel);
        Controls.Add(layout);

        prompt.Finished += OnPromptFinished;
        FormClosed += (_, _) =>
        {
            prompt.Finished -= OnPromptFinished;
            prompt.Cancel(); // no-op if pairing already finished
        };
    }

    protected override void OnShown(EventArgs e)
    {
        base.OnShown(e);
        Activate();
        if (_prompt.IsFinished) Close(); // finished before the window appeared
    }

    private void OnPromptFinished(bool success, string message)
    {
        if (IsDisposed) return;
        try { BeginInvoke(Close); } catch (InvalidOperationException) { }
    }
}
