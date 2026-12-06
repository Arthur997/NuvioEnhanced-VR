import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import javax.imageio.ImageIO;

/**
 * Generates the texture that fades the light of the screen along the walls, ceiling and floor.
 *
 * Run from the repository root with a JDK 17+:
 *   java -Djava.awt.headless=true androidApp/quest3d/GenerateGlowFalloff.java \
 *       androidApp/src/full/res/drawable-nodpi/quest3d_glow_falloff.png
 *
 * White at the left edge, where the surface meets the screen wall, fading to nothing at the right
 * edge. The fade is quick at first and long at the end, the way light falls off a wall it grazes.
 */
public class GenerateGlowFalloff {
    static final int WIDTH = 256;
    static final int HEIGHT = 4;

    public static void main(String[] args) throws IOException {
        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < WIDTH; x++) {
            float remaining = 1f - x / (float) (WIDTH - 1);
            int level = Math.round(255f * remaining * remaining * remaining);
            // The same level in every channel: it works both as a colour to add and as an opacity.
            int pixel = level << 24 | level << 16 | level << 8 | level;
            for (int y = 0; y < HEIGHT; y++) image.setRGB(x, y, pixel);
        }
        File output = new File(args[0]);
        output.getParentFile().mkdirs();
        ImageIO.write(image, "png", output);
        System.out.println("Wrote " + output);
    }
}
