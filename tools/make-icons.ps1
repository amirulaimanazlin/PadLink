# Makes every app icon from docs\brand\logo.png (white mouse on purple #7D49FC):
#  - Android: adaptive launcher icon (purple background + white mouse), plus legacy PNGs.
#  - PC: PadLink.ico (the colours reversed: purple mouse, no background) and logo-mask.png,
#    the mouse shape the tray icon is tinted from at runtime.
#   powershell -ExecutionPolicy Bypass -File tools\make-icons.ps1
$ErrorActionPreference = 'Stop'
$root = Resolve-Path (Join-Path $PSScriptRoot '..')
Add-Type -AssemblyName System.Drawing
Add-Type -ReferencedAssemblies System.Drawing -TypeDefinition @'
using System; using System.Drawing; using System.Drawing.Drawing2D; using System.Drawing.Imaging; using System.IO;
using System.Collections.Generic; using System.Runtime.InteropServices;
public static class IconMaker {
    // White-on-purple logo -> white mouse with alpha (the purple removed), cropped to a square.
    public static Bitmap Mask(string path, out Color bg) {
        using (var src = new Bitmap(path)) {
            bg = src.GetPixel(4, 4);
            int w = src.Width, h = src.Height;
            var data = src.LockBits(new Rectangle(0, 0, w, h), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
            var px = new byte[w * h * 4]; Marshal.Copy(data.Scan0, px, 0, px.Length); src.UnlockBits(data);
            int minX = w, minY = h, maxX = 0, maxY = 0;
            var outPx = new byte[px.Length];
            for (int i = 0; i < w * h; i++) {
                // Green goes from the purple's (~73) to white's 255: use it as coverage.
                double a = (px[i * 4 + 1] - bg.G) / (255.0 - bg.G);
                byte alpha = (byte)Math.Max(0, Math.Min(255, Math.Round(a * 255)));
                if (alpha < 8) alpha = 0;
                outPx[i * 4] = outPx[i * 4 + 1] = outPx[i * 4 + 2] = 255; outPx[i * 4 + 3] = alpha;
                if (alpha > 0) { int x = i % w, y = i / w; minX = Math.Min(minX, x); maxX = Math.Max(maxX, x); minY = Math.Min(minY, y); maxY = Math.Max(maxY, y); }
            }
            var full = new Bitmap(w, h, PixelFormat.Format32bppArgb);
            var d2 = full.LockBits(new Rectangle(0, 0, w, h), ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
            Marshal.Copy(outPx, 0, d2.Scan0, outPx.Length); full.UnlockBits(d2);
            int side = Math.Max(maxX - minX, maxY - minY) + 1;
            var sq = new Bitmap(side, side, PixelFormat.Format32bppArgb);
            using (var g = Graphics.FromImage(sq)) {
                g.DrawImage(full, new Rectangle((side - (maxX - minX + 1)) / 2, (side - (maxY - minY + 1)) / 2, maxX - minX + 1, maxY - minY + 1),
                    new Rectangle(minX, minY, maxX - minX + 1, maxY - minY + 1), GraphicsUnit.Pixel);
            }
            full.Dispose();
            return sq;
        }
    }
    // The mask tinted with a colour, scaled to fill `fill` of a size x size canvas, optional background.
    public static Bitmap Render(Bitmap mask, int size, double fill, Color tint, Color? background) {
        var bmp = new Bitmap(size, size, PixelFormat.Format32bppArgb);
        using (var g = Graphics.FromImage(bmp)) {
            g.InterpolationMode = InterpolationMode.HighQualityBicubic; g.SmoothingMode = SmoothingMode.HighQuality; g.PixelOffsetMode = PixelOffsetMode.HighQuality;
            if (background.HasValue) g.Clear(background.Value);
            int inner = (int)Math.Round(size * fill), off = (size - inner) / 2;
            var cm = new ColorMatrix(new float[][] {
                new float[] { 0, 0, 0, 0, 0 }, new float[] { 0, 0, 0, 0, 0 }, new float[] { 0, 0, 0, 0, 0 },
                new float[] { 0, 0, 0, 1, 0 }, new float[] { tint.R / 255f, tint.G / 255f, tint.B / 255f, 0, 1 } });
            using (var ia = new ImageAttributes()) {
                ia.SetColorMatrix(cm);
                g.DrawImage(mask, new Rectangle(off, off, inner, inner), 0, 0, mask.Width, mask.Height, GraphicsUnit.Pixel, ia);
            }
        }
        return bmp;
    }
    public static void Png(Bitmap b, string path) { Directory.CreateDirectory(Path.GetDirectoryName(path)); b.Save(path, ImageFormat.Png); }
    // .ico with PNG-compressed entries (Vista+).
    public static void Ico(IList<Bitmap> images, string path) {
        var pngs = new List<byte[]>();
        foreach (var b in images) using (var ms = new MemoryStream()) { b.Save(ms, ImageFormat.Png); pngs.Add(ms.ToArray()); }
        using (var fs = File.Create(path)) using (var w = new BinaryWriter(fs)) {
            w.Write((short)0); w.Write((short)1); w.Write((short)images.Count);
            int offset = 6 + 16 * images.Count;
            for (int i = 0; i < images.Count; i++) {
                int s = images[i].Width;
                w.Write((byte)(s >= 256 ? 0 : s)); w.Write((byte)(s >= 256 ? 0 : s)); w.Write((byte)0); w.Write((byte)0);
                w.Write((short)1); w.Write((short)32); w.Write(pngs[i].Length); w.Write(offset); offset += pngs[i].Length;
            }
            foreach (var p in pngs) w.Write(p);
        }
    }
}
'@

$bg = [Drawing.Color]::Empty
$mask = [IconMaker]::Mask((Join-Path $root 'docs\brand\logo.png'), [ref]$bg)
$white = [Drawing.Color]::White
"Logo purple: #{0:X2}{1:X2}{2:X2}" -f $bg.R, $bg.G, $bg.B

# Android. Adaptive icon: 108dp canvas, keep the mouse inside the 66dp safe circle.
$res = Join-Path $root 'android\app\src\main\res'
$densities = @{ mdpi = 1.0; hdpi = 1.5; xhdpi = 2.0; xxhdpi = 3.0; xxxhdpi = 4.0 }
foreach ($d in $densities.Keys) {
    $s = $densities[$d]
    $fg = [IconMaker]::Render($mask, [int](108 * $s), 0.50, $white, $null)
    [IconMaker]::Png($fg, "$res\mipmap-$d\ic_launcher_foreground.png"); $fg.Dispose()
    # Legacy square icon for launchers without adaptive icons (same look as the logo).
    $legacy = [IconMaker]::Render($mask, [int](48 * $s), 0.62, $white, $bg)
    [IconMaker]::Png($legacy, "$res\mipmap-$d\ic_launcher.png"); $legacy.Dispose()
}
# In-app logo (a plain PNG: Compose can't draw the adaptive launcher icon).
$inApp = [IconMaker]::Render($mask, 192, 0.62, $white, $bg); [IconMaker]::Png($inApp, "$res\drawable-nodpi\padlink_logo.png"); $inApp.Dispose()
New-Item -ItemType Directory -Force "$res\mipmap-anydpi-v26", "$res\values" | Out-Null
$adaptive = @'
<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
    <monochrome android:drawable="@mipmap/ic_launcher_foreground" />
</adaptive-icon>
'@
[IO.File]::WriteAllText("$res\mipmap-anydpi-v26\ic_launcher.xml", $adaptive)
[IO.File]::WriteAllText("$res\values\ic_launcher_background.xml", ("<?xml version=`"1.0`" encoding=`"utf-8`"?>`n<resources>`n    <color name=`"ic_launcher_background`">#{0:X2}{1:X2}{2:X2}</color>`n</resources>`n" -f $bg.R, $bg.G, $bg.B))

# PC: colours reversed, no background.
$pc = Join-Path $root 'pc\PadLink.Pc\Assets'
New-Item -ItemType Directory -Force $pc | Out-Null
$sizes = 16, 20, 24, 32, 40, 48, 64, 128, 256
$imgs = New-Object 'System.Collections.Generic.List[System.Drawing.Bitmap]'
foreach ($s in $sizes) { $imgs.Add([IconMaker]::Render($mask, $s, 1.0, $bg, $null)) }
[IconMaker]::Ico($imgs, "$pc\PadLink.ico")
$m = [IconMaker]::Render($mask, 256, 1.0, $white, $null); [IconMaker]::Png($m, "$pc\logo-mask.png"); $m.Dispose()
$prev = [IconMaker]::Render($mask, 256, 1.0, $bg, $null); [IconMaker]::Png($prev, (Join-Path $root 'docs\brand\logo-pc.png')); $prev.Dispose()
foreach ($i in $imgs) { $i.Dispose() }
$mask.Dispose()
'Icons written.'
