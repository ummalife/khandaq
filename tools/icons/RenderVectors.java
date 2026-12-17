import com.android.ide.common.vectordrawable.VdPreview;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.imageio.ImageIO;

/**
 * Renders Android VectorDrawables with Android Studio's own renderer (VdPreview of sdk-common) into a sheet laid out
 * as the sheet of SVGs that verify_render.py had Edge draw, and compares them cell by cell.
 *
 * Run by tools/icons/verify_render.py, which finds the jars in the Gradle cache:
 * java -cp JARS RenderVectors.java LIST SIZE COLUMNS SVG_SHEET OUT_DIR
 * LIST has one line per icon: its label, a tab, the drawable's path. Prints one line per icon: the label, the
 * share of ink that differs and the ratio of the ink of the vector to that of the SVG; writes vectors.png and
 * side-by-side.png into OUT_DIR.
 */
public class RenderVectors
{
    public static void main(final String[] args) throws Exception
    {
        final List<String[]> items = new ArrayList<>();
        for (final String line : Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8))
        {
            if (!line.isBlank())
            {
                items.add(line.split("\t", 2));
            }
        }
        final int size = Integer.parseInt(args[1]);
        final int columns = Integer.parseInt(args[2]);
        final BufferedImage svgSheet = ImageIO.read(new File(args[3]));
        final File out = new File(args[4]);
        final int rows = (items.size() + columns - 1) / columns;
        final BufferedImage vectors = new BufferedImage(columns * size, rows * size, BufferedImage.TYPE_INT_RGB);
        final Graphics2D sheet = vectors.createGraphics();
        sheet.setColor(Color.WHITE);
        sheet.fillRect(0, 0, vectors.getWidth(), vectors.getHeight());

        final int label = 14;
        final BufferedImage pairs = new BufferedImage(columns * (2 * size + 8), rows * (size + label), BufferedImage.TYPE_INT_RGB);
        final Graphics2D montage = pairs.createGraphics();
        montage.setColor(Color.WHITE);
        montage.fillRect(0, 0, pairs.getWidth(), pairs.getHeight());
        montage.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        montage.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));

        for (int i = 0; i < items.size(); i++)
        {
            final String name = items.get(i)[0];
            // The tint, or a colour given as a theme attribute (the brand mark), is a resource the renderer cannot
            // resolve; the paths are drawn in black.
            final String xml = Files.readString(Path.of(items.get(i)[1]), StandardCharsets.UTF_8)
                    .replaceAll("android:tint=\"[^\"]*\"", "")
                    .replaceAll("android:(fill|stroke)Color=\"\\?attr/[^\"]*\"", "android:$1Color=\"#FF000000\"");
            final StringBuilder errors = new StringBuilder();
            final BufferedImage image = VdPreview.getPreviewFromVectorXml(VdPreview.TargetSize.createFromMaxDimension(size), xml, errors);
            final int x = (i % columns) * size;
            final int y = (i / columns) * size;
            if (image == null || errors.length() > 0)
            {
                System.out.println(name + "\tERROR\t" + errors.toString().replace('\n', ' '));
                continue;
            }
            sheet.drawImage(image, x + (size - image.getWidth()) / 2, y + (size - image.getHeight()) / 2, null);

            // Both renderers anti-alias, and Java2D may set a line half a pixel off: the score is the best of the
            // shifts by up to one pixel, the share of ink that still differs.
            double score = Double.MAX_VALUE;
            double ratio = 0;
            for (int sy = -1; sy <= 1; sy++)
            {
                for (int sx = -1; sx <= 1; sx++)
                {
                    double inkSvg = 0;
                    double inkVector = 0;
                    double differ = 0;
                    for (int dy = 1; dy < size - 1; dy++)
                    {
                        for (int dx = 1; dx < size - 1; dx++)
                        {
                            final double a = ink(svgSheet.getRGB(x + dx, y + dy));
                            final double b = ink(vectors.getRGB(x + dx + sx, y + dy + sy));
                            inkSvg += a;
                            inkVector += b;
                            differ += Math.abs(a - b);
                        }
                    }
                    final double shifted = differ / Math.max(1e-9, Math.max(inkSvg, inkVector));
                    if (shifted < score)
                    {
                        score = shifted;
                        ratio = inkVector / Math.max(1e-9, inkSvg);
                    }
                }
            }
            System.out.println(name + "\t" + String.format(Locale.ROOT, "%.4f\t%.3f", score, ratio));

            final int px = (i % columns) * (2 * size + 8);
            final int py = (i / columns) * (size + label);
            montage.drawImage(svgSheet.getSubimage(x, y, size, size), px, py, null);
            montage.drawImage(vectors.getSubimage(x, y, size, size), px + size, py, null);
            montage.setColor(score > 0.15 ? Color.RED : Color.DARK_GRAY);
            montage.drawString(name, px + 2, py + size + 11);
        }
        out.mkdirs();
        ImageIO.write(vectors, "png", new File(out, "vectors.png"));
        ImageIO.write(pairs, "png", new File(out, "side-by-side.png"));
    }

    /** The share of black in a pixel drawn on white. */
    private static double ink(final int rgb)
    {
        final int r = (rgb >> 16) & 0xff;
        final int g = (rgb >> 8) & 0xff;
        final int b = rgb & 0xff;
        return 1.0 - (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
    }
}
