package dev.rifts;

import org.bukkit.Location;
import org.bukkit.World;

import java.util.UUID;

final class Rift {
    boolean breach, leaky, broken;
    double x, y, z;
    int age, grayAt, hp;
    UUID hitbox;

    Rift(boolean breach, double x, double y, double z, boolean leaky, int grayAt, int hp) {
        this.breach = breach; this.x = x; this.y = y; this.z = z;
        this.leaky = leaky; this.grayAt = grayAt; this.hp = hp;
    }

    Location loc(World w) { return new Location(w, x, y, z); }

    /** Серый и ещё не разбит. */
    boolean gray() { return breach && !broken && age >= grayAt; }

    String save() { return breach + "," + x + "," + y + "," + z + "," + leaky + "," + age + "," + grayAt + "," + hp + "," + broken; }

    static Rift load(String s) {
        String[] a = s.split(",");
        Rift r = new Rift(Boolean.parseBoolean(a[0]), Double.parseDouble(a[1]), Double.parseDouble(a[2]),
                Double.parseDouble(a[3]), Boolean.parseBoolean(a[4]), Integer.parseInt(a[6]), Integer.parseInt(a[7]));
        r.age = Integer.parseInt(a[5]);
        r.broken = Boolean.parseBoolean(a[8]);
        return r;
    }
}
