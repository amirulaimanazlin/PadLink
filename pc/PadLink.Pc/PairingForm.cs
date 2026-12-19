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
        AutoScaleMode = AutoScaleMode.Dpi;
        AutoScaleDimensions = new SizeF(96F, 96F);
        ClientSize = new Size(400, 262);
        Font = new Font("Segoe UI", 10F);
        BackColor = Color.White;

        var heading = new Label
        {
            Text = $"“{prompt.PhoneName}” wants to pair with this PC.",
            AutoSize = false,
            TextAlign = ContentAlignment.MiddleCenter,
            Bounds = new Rectangle(16, 16, 368, 40),
        };

        var code = new Label
        {
            Name = "Code",
            Text = $"{prompt.Code[..3]} {prompt.Code[3..]}",
            Font = new Font("Segoe UI Semibold", 34F),
            ForeColor = Color.FromArgb(34, 120, 70),
            AutoSize = false,
            TextAlign = ContentAlignment.MiddleCenter,
            Bounds = new Rectangle(16, 60, 368, 70),
        };

        var hint = new Label
        {
            Text = "Type this code on your phone.\nOnly pair phones you own: a paired phone\ncan control this PC.",
            ForeColor = Color.DimGray,
            AutoSize = false,
            TextAlign = ContentAlignment.MiddleCenter,
            Bounds = new Rectangle(16, 132, 368, 66),
        };

        var cancel = new Button
        {
            Text = "Cancel",
            Bounds = new Rectangle(150, 210, 100, 34),
            DialogResult = DialogResult.Cancel,
        };
        CancelButton = cancel;

        Controls.AddRange([heading, code, hint, cancel]);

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
