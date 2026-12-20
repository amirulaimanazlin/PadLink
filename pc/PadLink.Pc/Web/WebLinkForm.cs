using QRCoder;

namespace PadLink.Pc.Web;

/// <summary>Shows a QR code a phone's camera can scan to open the web version.</summary>
internal sealed class WebLinkForm : Form
{
    private readonly PictureBox _qr;
    private readonly TextBox _url;

    public WebLinkForm(IReadOnlyList<string> urls)
    {
        Text = "PadLink — Use from a phone's browser";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        MinimizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        AutoScaleMode = AutoScaleMode.Dpi;
        AutoScaleDimensions = new SizeF(96F, 96F);
        ClientSize = new Size(420, 560);
        Font = new Font("Segoe UI", 10F);
        BackColor = Color.White;

        var heading = new Label
        {
            Text = "Scan with your phone's camera",
            Font = new Font("Segoe UI Semibold", 13F),
            AutoSize = false,
            TextAlign = ContentAlignment.MiddleCenter,
            Bounds = new Rectangle(16, 12, 388, 32),
        };

        _qr = new PictureBox
        {
            Bounds = new Rectangle(70, 50, 280, 280),
            SizeMode = PictureBoxSizeMode.Zoom,
        };

        _url = new TextBox
        {
            ReadOnly = true,
            BorderStyle = BorderStyle.None,
            BackColor = Color.White,
            TextAlign = HorizontalAlignment.Center,
            Font = new Font("Consolas", 11F),
            Bounds = new Rectangle(16, 338, 388, 24),
        };

        Controls.AddRange([heading, _qr, _url]);
        int y = 366;

        if (urls.Count > 1)
        {
            // Several networks (e.g. Wi-Fi and Ethernet): let the user pick the phone's one.
            var picker = new ComboBox
            {
                DropDownStyle = ComboBoxStyle.DropDownList,
                Bounds = new Rectangle(70, y, 280, 28),
            };
            picker.Items.AddRange(urls.Cast<object>().ToArray());
            picker.SelectedIndexChanged += (_, _) => ShowUrl((string)picker.SelectedItem!);
            Controls.Add(picker);
            picker.SelectedIndex = 0;
            y += 36;
        }
        else if (urls.Count == 1)
        {
            ShowUrl(urls[0]);
        }
        else
        {
            _url.Text = "This PC isn't on a network.";
        }

        var hint = new Label
        {
            Text = "The phone must be on the same Wi-Fi as this PC.\n\n" +
                   "The first time, the browser warns that the connection isn't private: " +
                   "PadLink makes its own certificate, which browsers don't know. " +
                   "Tap Advanced → Proceed. Then pair with the code this PC shows.\n\n" +
                   "Tip: “Add to Home screen” gives the page an icon.",
            ForeColor = Color.DimGray,
            AutoSize = false,
            Bounds = new Rectangle(24, y + 4, 372, 150),
        };

        var close = new Button
        {
            Text = "Close",
            Bounds = new Rectangle(160, ClientSize.Height - 46, 100, 34),
            DialogResult = DialogResult.Cancel,
        };
        CancelButton = close;
        Controls.AddRange([hint, close]);
    }

    private void ShowUrl(string url)
    {
        _url.Text = url;
        using var generator = new QRCodeGenerator();
        using var data = generator.CreateQrCode(url, QRCodeGenerator.ECCLevel.M);
        var png = new PngByteQRCode(data).GetGraphic(10);
        var old = _qr.Image;
        using (var ms = new MemoryStream(png))
        using (var decoded = Image.FromStream(ms))
            _qr.Image = new Bitmap(decoded); // a copy, so it doesn't depend on the stream
        old?.Dispose();
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing) _qr.Image?.Dispose();
        base.Dispose(disposing);
    }
}
