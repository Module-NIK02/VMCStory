package dev.rifts;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;

import java.util.Random;

/** Все частицы. */
final class Fx {
    static final Color CORE = Color.fromRGB(75, 0, 130), EDGE = Color.fromRGB(215, 160, 255);
    static final Color GRAY = Color.fromRGB(80, 80, 80), GRAY_EDGE = Color.fromRGB(190, 190, 190);

    static void dust(World w, double x, double y, double z, Color c, float size) {
        w.spawnParticle(Particle.DUST, x, y, z, 1, 0.04, 0.04, 0.04, 0, new Particle.DustOptions(c, size), true);
    }

    /** Рваная трещина: тёмная середина, светлые края. gray: 0 фиолетовый, 1 серый. */
    static void crack(Location l, double height, double width, long seed, double gray) {
        World w = l.getWorld();
        if (!w.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) return;
        Random shape = new Random(seed);
        double angle = shape.nextDouble() * Math.PI, dx = Math.cos(angle), dz = Math.sin(angle);
        Color core = mix(CORE, GRAY, gray), edge = mix(EDGE, GRAY_EDGE, gray);
        int steps = (int) (height * 5);
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            double half = width * Math.sin(Math.PI * t) * (0.6 + shape.nextDouble() * 0.6);
            double off = (shape.nextDouble() - 0.5) * width * 0.6;
            double y = l.getY() + t * height;
            for (double s = -1; s <= 1; s += 0.5) {
                double d = off + s * half;
                boolean rim = Math.abs(s) == 1;
                dust(w, l.getX() + dx * d, y, l.getZ() + dz * d, rim ? edge : core, rim ? 0.8f : 1.4f);
            }
        }
    }

    /** Подтёки из нескольких разных точек. */
    static void leak(Location l, long seed) {
        Random r = new Random(seed ^ 0x5EEDL);
        int points = 2 + r.nextInt(3);
        for (int i = 0; i < points; i++) {
            l.getWorld().spawnParticle(Particle.FALLING_OBSIDIAN_TEAR,
                    l.getX() + r.nextDouble() * 2 - 1, l.getY() + 0.5 + r.nextDouble() * 3,
                    l.getZ() + r.nextDouble() * 2 - 1, 1, 0, 0, 0, 0, null, true);
        }
    }

    static void smoke(Location l) {
        for (int i = 0; i < 12; i++) {
            double r = Math.random() * 1.5, a = Math.random() * Math.PI * 2;
            dust(l.getWorld(), l.getX() + Math.cos(a) * r, l.getY() + Math.random() * 6,
                    l.getZ() + Math.sin(a) * r, Math.random() < 0.5 ? CORE : EDGE, 2.5f);
        }
    }

    static void line(Location from, Location to, double part) {
        World w = from.getWorld();
        double len = from.distance(to) * Math.min(1, part);
        if (len <= 0) return;
        var step = to.toVector().subtract(from.toVector()).normalize();
        for (double d = 0; d < len; d += 1.5) {
            Location p = from.clone().add(step.clone().multiply(d));
            if (w.isChunkLoaded(p.getBlockX() >> 4, p.getBlockZ() >> 4)) dust(w, p.getX(), p.getY(), p.getZ(), EDGE, 3f);
        }
    }

    private static Color mix(Color a, Color b, double t) {
        return Color.fromRGB((int) (a.getRed() + (b.getRed() - a.getRed()) * t),
                (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }
}
