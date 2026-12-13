import dev.calendarquiet.desktop.DesignKt;
import java.io.*;
import java.nio.file.*;
import javax.imageio.ImageIO;

// Use the same artwork as the window and tray, including on build hosts without a display.
class Icons {
    public static void main(String[] args) throws IOException {
        var out = Path.of(args[0]);
        ImageIO.write(DesignKt.logo(256), "png", out.resolve("TimeLeft.png").toFile());
        var data = new ByteArrayOutputStream();
        var icons = new DataOutputStream(data);
        int size = 128;
        for (String type : new String[] {"ic07", "ic08", "ic09", "ic10"}) {
            var png = new ByteArrayOutputStream();
            ImageIO.write(DesignKt.logo(size), "png", png);
            icons.writeBytes(type);
            icons.writeInt(png.size() + 8);
            png.writeTo(icons);
            size *= 2;
        }
        try (var file = new DataOutputStream(Files.newOutputStream(out.resolve("TimeLeft.icns")))) {
            file.writeBytes("icns");
            file.writeInt(data.size() + 8);
            data.writeTo(file);
        }
    }
}
