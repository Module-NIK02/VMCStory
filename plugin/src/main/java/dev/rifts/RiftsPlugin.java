package dev.rifts;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.File;
import java.io.IOException;
import java.util.*;

public final class RiftsPlugin extends JavaPlugin implements Listener {
    enum Stage { IDLE, LEAKS, RIFTS, BREACH, BEAM, HUGE, FINAL, WAIT, PORTAL, DONE }

    private static final String CHANNEL = "rifts:visual", MOB_TAG = "rift_mob";
    private static final int STEP = 5; // тиков между обновлениями

    private final List<Rift> rifts = new ArrayList<>();
    private final List<Rift> beacons = new ArrayList<>();
    private final Set<UUID> mobs = new HashSet<>();
    private final Map<UUID, Integer> standing = new HashMap<>();
    private final Map<UUID, Long> hitCooldown = new HashMap<>();
    private final Map<UUID, Location> returns = new HashMap<>();
    private final Random random = new Random();
    private Stage stage = Stage.IDLE;
    private World world, reflection;
    private Location center;
    private long portalAt;
    private int ticks, beamTicks, craterLayer, eritsLeft, eritonsLeft;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getMessenger().registerOutgoingPluginChannel(this, CHANNEL);
        getServer().getPluginManager().registerEvents(this, this);
        // миры загружаем после старта сервера
        getServer().getScheduler().runTask(this, () -> {
            world = Bukkit.getWorld(getConfig().getString("world", "world"));
            if (world == null) world = Bukkit.getWorlds().get(0);
            reflection = new WorldCreator(getConfig().getString("reflection-world", "reflection")).copy(world).createWorld();
            loadData();
            getServer().getScheduler().runTaskTimer(this, this::tick, STEP, STEP);
        });
    }

    @Override
    public void onDisable() {
        if (world != null) saveData();
    }

    // ---------- команды ----------

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 0 || world == null) return false;
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "act1" -> { reset(); stage = Stage.LEAKS; title("Акт 1", "Утечки"); }
            case "act2" -> {
                reset();
                stage = Stage.RIFTS;
                title("Акт 2", "Разломы");
                for (int i = 0; i < getConfig().getInt("ambient-rifts"); i++)
                    rifts.add(randomRift(false, getConfig().getInt("ambient-radius")));
            }
            case "add" -> {
                if (!(sender instanceof Player p) || !p.getWorld().equals(world)) return fail(sender, "Только игроком в основном мире");
                Location l = p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(5));
                rifts.add(new Rift(false, l.getX(), l.getY(), l.getZ(), true, 0, 0));
            }
            case "breach" -> {
                if (stage != Stage.RIFTS) return fail(sender, "Сначала /rift act2");
                clearRifts();
                stage = Stage.BREACH;
                broadcast("Критическая проблема: Отражение попадает в мир!", NamedTextColor.DARK_RED);
                for (int i = 0; i < 10; i++) rifts.add(randomRift(true, getConfig().getInt("breach-radius")));
                for (Player p : Bukkit.getOnlinePlayers()) p.playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 1f, 0.5f);
            }
            case "final" -> {
                if (stage != Stage.HUGE) return fail(sender, "Большой разлом ещё не открыт");
                startFinal();
            }
            case "portal" -> {
                if (stage != Stage.WAIT) return fail(sender, "Сначала разбейте все маяки");
                portalAt = System.currentTimeMillis();
            }
            case "home" -> {
                if (sender instanceof Player p && p.getWorld().equals(reflection)) leaveReflection(p);
            }
            case "status" -> {
                sender.sendMessage("Стадия: " + stage + ", мобов: " + (mobs.size() + eritsLeft + eritonsLeft));
                for (Rift r : rifts) sender.sendMessage((r.broken ? "[разбит] " : r.gray() ? "[СЕРЫЙ] " : "[разлом] ")
                        + (int) r.x + " " + (int) r.y + " " + (int) r.z);
            }
            case "stop" -> {
                reset();
                if (reflection != null) for (Player p : List.copyOf(reflection.getPlayers())) leaveReflection(p);
            }
            default -> { return false; }
        }
        saveData();
        sender.sendMessage("Готово: " + stage);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (args.length != 1) return List.of();
        return java.util.stream.Stream.of("act1", "act2", "add", "breach", "final", "portal", "home", "status", "stop")
                .filter(s -> s.startsWith(args[0])).toList();
    }

    private boolean fail(CommandSender s, String msg) { s.sendMessage(msg); return true; }

    private void reset() {
        clearRifts();
        beacons.forEach(b -> { removeHitbox(b); if (!b.broken) b.loc(world).getBlock().setType(Material.AIR); });
        beacons.clear();
        mobs.forEach(id -> { Entity e = Bukkit.getEntity(id); if (e != null) e.remove(); });
        mobs.clear();
        standing.clear();
        stage = Stage.IDLE;
        beamTicks = craterLayer = eritsLeft = eritonsLeft = 0;
        center = null;
    }

    private void clearRifts() {
        rifts.forEach(this::removeHitbox);
        rifts.clear();
    }

    private Rift randomRift(boolean breach, int radius) {
        double a = random.nextDouble() * Math.PI * 2, d = 50 + Math.sqrt(random.nextDouble()) * (radius - 50);
        int x = (int) (Math.cos(a) * d), z = (int) (Math.sin(a) * d);
        int y = world.getHighestBlockYAt(x, z) + 2;
        int gray = getConfig().getInt("gray-after-seconds") * 20;
        return new Rift(breach, x + 0.5, y, z + 0.5, random.nextBoolean(),
                gray + random.nextInt(gray + 1), getConfig().getInt("rift-hits"));
    }

    // ---------- главный цикл ----------

    private void tick() {
        ticks += STEP;
        if (stage == Stage.BREACH) tickBreach();
        if (stage == Stage.RIFTS || stage == Stage.BREACH)
            for (Rift r : rifts) drawRift(r);
        if (stage == Stage.BEAM) tickBeam();
        if (stage.ordinal() >= Stage.HUGE.ordinal() && stage != Stage.DONE) tickHuge();
        for (Player p : Bukkit.getOnlinePlayers()) tickPlayer(p);
        if (ticks % 1200 == 0) saveData();
    }

    private void drawRift(Rift r) {
        Location l = r.loc(world);
        if (r.broken) { if (world.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) Fx.smoke(l); return; }
        double gray = r.breach ? Math.min(1, (double) r.age / r.grayAt) : 0;
        Fx.crack(l, 4, 1.2, Double.doubleToLongBits(r.x * 31 + r.z), gray);
        if (r.leaky && world.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) Fx.leak(l, Double.doubleToLongBits(r.x));
        if (r.gray()) keepHitbox(r, 3f, 4f);
    }

    private void tickBreach() {
        int limit = getConfig().getInt("explode-after-seconds") * 20;
        for (int i = 0; i < rifts.size(); i++) {
            Rift r = rifts.get(i);
            if (r.broken) continue;
            r.age += STEP;
            if (r.age == r.grayAt - r.grayAt % STEP + STEP)
                broadcast("Разлом посерел: " + (int) r.x + " " + (int) r.y + " " + (int) r.z, NamedTextColor.GRAY);
            if (r.age >= r.grayAt + limit) {
                explode(r);
                rifts.set(i, randomRift(true, getConfig().getInt("breach-radius")));
            }
        }
        if (!rifts.isEmpty() && rifts.stream().allMatch(r -> r.broken)) {
            stage = Stage.BEAM;
            beamTicks = 0;
            broadcast("Все разломы разбиты... Что-то поднимается в небо.", NamedTextColor.LIGHT_PURPLE);
            saveData();
        }
    }

    private void explode(Rift r) {
        removeHitbox(r);
        Location l = r.loc(world);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, l, 3, 2, 2, 2, 0, null, true);
        world.playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 8f, 0.6f);
        for (Player p : world.getPlayers()) {
            if (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE) continue;
            double d = p.getLocation().distance(l);
            if (d <= 10) p.setHealth(0);
            else if (d <= 100) p.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 200, 1));
        }
        broadcast("Серый разлом взорвался! Где-то открылся новый.", NamedTextColor.RED);
    }

    /** 0-5 c вверх до "барьера", 5-10 c течёт к центру, 10-13 c луч вниз, затем кратер. */
    private void tickBeam() {
        beamTicks += STEP;
        int sky = world.getMaxHeight() - 5;
        Location top = new Location(world, 0.5, sky, 0.5);
        for (Rift r : rifts) {
            Location base = r.loc(world), up = new Location(world, r.x, sky, r.z);
            Fx.line(base, up, beamTicks / 100.0);
            if (beamTicks > 100) Fx.line(up, top, (beamTicks - 100) / 100.0);
        }
        if (beamTicks > 200) {
            if (center == null) center = new Location(world, 0.5, world.getHighestBlockYAt(0, 0), 0.5);
            Fx.line(top, center, (beamTicks - 200) / 60.0);
        }
        if (beamTicks >= 260) {
            stage = Stage.HUGE;
            craterLayer = 0;
            clearRifts();
            world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 20, 8, 3, 8, 0, null, true);
            for (Player p : world.getPlayers()) p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_DEATH, 1f, 0.5f);
            broadcast("На нулевых координатах открылся огромный разлом!", NamedTextColor.DARK_PURPLE);
            saveData();
        }
    }

    /** Кратер копается по слою за обновление, чтобы сервер не зависал. */
    private void digCrater() {
        int radius = getConfig().getInt("crater-radius"), depth = radius / 2;
        if (craterLayer > depth + 8) return;
        int dy = 8 - craterLayer++; // от +8 вниз до -depth
        double r = dy >= 0 ? radius : radius * Math.sqrt(Math.max(0, 1 - Math.pow((double) dy / depth, 2)));
        for (int x = (int) -r; x <= r; x++)
            for (int z = (int) -r; z <= r; z++) {
                if (x * x + z * z > r * r) continue;
                Block b = world.getBlockAt(x, center.getBlockY() + dy, z);
                if (!b.getType().isAir() && b.getType() != Material.BEDROCK) b.setType(Material.AIR, false);
            }
    }

    private void tickHuge() {
        if (center == null) return;
        digCrater();
        Location base = center.clone().subtract(0, 6, 0);
        Fx.crack(base, 30, 8, 42, 0);
        Fx.leak(base.clone().add(0, 10, 0), ticks / 40);

        if (stage == Stage.HUGE || stage == Stage.FINAL) debuff();
        if (stage == Stage.FINAL) {
            for (Rift b : beacons) {
                if (b.broken) continue;
                keepHitbox(b, 1.6f, 2f);
                Fx.line(b.loc(world).add(0, 1, 0), center.clone().add(0, 10, 0), 1);
            }
            if (beacons.stream().allMatch(b -> b.broken)) {
                stage = Stage.WAIT;
                portalAt = System.currentTimeMillis() + (long) (getConfig().getDouble("portal-delay-hours") * 3_600_000);
                broadcast("Маяки разрушены. Разлом затих... но надолго ли?", NamedTextColor.GREEN);
                saveData();
            }
        } else if (stage == Stage.WAIT && System.currentTimeMillis() >= portalAt) {
            stage = Stage.PORTAL;
            eritsLeft = getConfig().getInt("erits");
            eritonsLeft = getConfig().getInt("eritons");
            title("Разлом стал порталом", "Они идут");
            saveData();
        } else if (stage == Stage.PORTAL) {
            tickPortal();
        }
    }

    private void debuff() {
        int blind = getConfig().getInt("huge-blind-radius"), wither = getConfig().getInt("huge-wither-radius");
        for (Player p : world.getPlayers()) {
            double d = p.getLocation().distance(center);
            if (d <= blind) p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 60, 0, true, false));
            // не накладываем заново каждый тик, иначе урон от иссушения не проходит
            if (d <= wither && !p.hasPotionEffect(PotionEffectType.WITHER))
                p.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 100, 1));
        }
    }

    private void startFinal() {
        stage = Stage.FINAL;
        beacons.clear();
        int d = getConfig().getInt("beacon-distance");
        int[][] dirs = {{d, 0}, {-d, 0}, {0, d}, {0, -d}};
        for (int[] o : dirs) {
            int y = world.getHighestBlockYAt(o[0], o[1]) + 1;
            world.getBlockAt(o[0], y, o[1]).setType(Material.BEACON);
            beacons.add(new Rift(false, o[0] + 0.5, y, o[1] + 0.5, false, 0, getConfig().getInt("beacon-hits")));
        }
        title("Акт 3", "Финал: разбейте 4 маяка");
    }

    private void tickPortal() {
        boolean near = world.getPlayers().stream().anyMatch(p -> p.getLocation().distance(center) < 96);
        if (near && ticks % 60 == 0) {
            for (int i = 0; i < 3 && eritsLeft + eritonsLeft > 0; i++) {
                boolean erit = eritsLeft > 0 && (eritonsLeft == 0 || random.nextInt(3) > 0);
                int x = random.nextInt(9) - 4, z = random.nextInt(9) - 4;
                Location l = new Location(world, x + 0.5, world.getHighestBlockYAt(x, z) + 1, z + 0.5);
                LivingEntity m = (LivingEntity) world.spawnEntity(l, erit ? EntityType.ZOMBIE : EntityType.WITHER_SKELETON);
                m.customName(Component.text(erit ? "Эрит" : "Эритон", NamedTextColor.LIGHT_PURPLE));
                m.addScoreboardTag(MOB_TAG);
                m.setRemoveWhenFarAway(false);
                mobs.add(m.getUniqueId());
                if (erit) eritsLeft--; else eritonsLeft--;
            }
        }
        if (eritsLeft + eritonsLeft == 0 && mobs.isEmpty()) {
            stage = Stage.DONE;
            title("Акт завершён", "Разлом закрыт");
            saveData();
        }
    }

    // ---------- игроки, отражение, визуал ----------

    private void tickPlayer(Player p) {
        int gray = 0, purple = 0;
        boolean inside = false;
        if (p.getWorld().equals(reflection)) {
            gray = 170;
            Location exit = returns.get(p.getUniqueId());
            if (exit != null) {
                Location here = exit.clone();
                here.setWorld(reflection);
                Fx.crack(here, 4, 1.2, 7, 1);
                // выйти: отойти, вернуться к серому разлому и постоять 10 секунд
                double d = p.getLocation().distance(here);
                int t = standing.getOrDefault(p.getUniqueId(), -1);
                if (d > 6) t = Math.max(t, 0);
                else if (d < 2.5 && t >= 0) t += STEP;
                standing.put(p.getUniqueId(), t);
                if (t >= 200) { leaveReflection(p); return; }
            }
        } else if (p.getWorld().equals(world) && (stage == Stage.RIFTS || stage == Stage.BREACH)) {
            double best = Double.MAX_VALUE;
            for (Rift r : rifts) if (!r.broken) best = Math.min(best, p.getLocation().distance(r.loc(world).add(0, 1, 0)));
            if (best < 16) purple = (int) (255 * (1 - best / 16));
            if (best < 8) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 60, 0, true, false));
                gray = 120;
            }
            inside = best < 2.5 && stage == Stage.RIFTS;
            int t = inside ? standing.getOrDefault(p.getUniqueId(), 0) + STEP : 0;
            standing.put(p.getUniqueId(), t);
            if (t >= getConfig().getInt("stay-seconds") * 20) { enterReflection(p); return; }
        } else if (p.getWorld().equals(world) && center != null && (stage == Stage.HUGE || stage == Stage.FINAL)) {
            gray = 90;
            purple = 100;
        }
        p.sendPluginMessage(this, CHANNEL, new byte[]{(byte) gray, (byte) purple});
    }

    private void enterReflection(Player p) {
        if (reflection == null) return;
        Location from = p.getLocation();
        returns.put(p.getUniqueId(), from.clone());
        standing.put(p.getUniqueId(), -1);
        Location to = from.clone();
        to.setWorld(reflection);
        if (!to.getBlock().isPassable() || !to.clone().add(0, 1, 0).getBlock().isPassable())
            to.setY(reflection.getHighestBlockYAt(to) + 1);
        p.teleport(to);
        p.showTitle(Title.title(Component.text("Отражение", NamedTextColor.GRAY), Component.empty()));
        saveData();
    }

    private void leaveReflection(Player p) {
        Location back = returns.remove(p.getUniqueId());
        p.teleport(back != null ? back : world.getSpawnLocation());
        standing.remove(p.getUniqueId());
        saveData();
    }

    // ---------- хитбоксы ----------

    private void keepHitbox(Rift r, float width, float height) {
        Location l = r.loc(world);
        if (!world.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) return;
        if (r.hitbox != null && Bukkit.getEntity(r.hitbox) != null) return;
        r.hitbox = world.spawn(l, Interaction.class, e -> {
            e.setInteractionWidth(width);
            e.setInteractionHeight(height);
            e.setPersistent(false);
        }).getUniqueId();
    }

    private void removeHitbox(Rift r) {
        Entity e = r.hitbox == null ? null : Bukkit.getEntity(r.hitbox);
        if (e != null) e.remove();
        r.hitbox = null;
    }

    @EventHandler
    public void onHit(PrePlayerAttackEntityEvent e) {
        UUID id = e.getAttacked().getUniqueId();
        List<Rift> all = new ArrayList<>(rifts);
        all.addAll(beacons);
        for (Rift r : all) {
            if (!id.equals(r.hitbox)) continue;
            e.setCancelled(true);
            Player p = e.getPlayer();
            long now = System.currentTimeMillis();
            if (now - hitCooldown.getOrDefault(p.getUniqueId(), 0L) < 400) return;
            hitCooldown.put(p.getUniqueId(), now);
            r.hp--;
            world.playSound(r.loc(world), Sound.BLOCK_GLASS_BREAK, 1.5f, 0.6f);
            p.sendActionBar(Component.text("Прочность: " + Math.max(0, r.hp), NamedTextColor.LIGHT_PURPLE));
            if (r.hp <= 0) {
                r.broken = true;
                removeHitbox(r);
                if (beacons.contains(r)) r.loc(world).getBlock().setType(Material.AIR);
                world.playSound(r.loc(world), Sound.ENTITY_ENDER_DRAGON_GROWL, 4f, 1.4f);
                saveData();
            }
            return;
        }
    }

    // ---------- защита отражения, мобы ----------

    private void protect(Cancellable e, World w, Player p) {
        if (w.equals(reflection) && (p == null || !p.hasPermission("rift.build"))) e.setCancelled(true);
    }

    @EventHandler public void onBreak(BlockBreakEvent e) { protect(e, e.getBlock().getWorld(), e.getPlayer()); }
    @EventHandler public void onPlace(BlockPlaceEvent e) { protect(e, e.getBlock().getWorld(), e.getPlayer()); }
    @EventHandler public void onEmpty(PlayerBucketEmptyEvent e) { protect(e, e.getBlock().getWorld(), e.getPlayer()); }
    @EventHandler public void onFill(PlayerBucketFillEvent e) { protect(e, e.getBlock().getWorld(), e.getPlayer()); }
    @EventHandler public void onExplode(EntityExplodeEvent e) { if (e.getLocation().getWorld().equals(reflection)) e.blockList().clear(); }
    @EventHandler public void onBlockExplode(BlockExplodeEvent e) { if (e.getBlock().getWorld().equals(reflection)) e.blockList().clear(); }

    @EventHandler
    public void onBeaconBreak(BlockBreakEvent e) {
        for (Rift b : beacons)
            if (!b.broken && b.loc(world).getBlock().equals(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler
    public void onSpawn(CreatureSpawnEvent e) {
        if (e.getLocation().getWorld().equals(reflection) && e.getEntity() instanceof Mob) e.setCancelled(true);
    }

    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        if (e.getWorld().equals(reflection)) e.getEntities().stream().filter(x -> x instanceof Mob).forEach(Entity::remove);
    }

    @EventHandler
    public void onCombust(EntityCombustEvent e) {
        if (e.getEntity().getScoreboardTags().contains(MOB_TAG)) e.setCancelled(true);
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        mobs.remove(e.getEntity().getUniqueId());
    }

    // ---------- сохранение ----------

    private void saveData() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("stage", stage.name());
        y.set("portalAt", portalAt);
        y.set("center", center);
        y.set("craterLayer", craterLayer);
        y.set("erits", eritsLeft);
        y.set("eritons", eritonsLeft);
        y.set("rifts", rifts.stream().map(Rift::save).toList());
        y.set("beacons", beacons.stream().map(Rift::save).toList());
        y.set("mobs", mobs.stream().map(UUID::toString).toList());
        returns.forEach((id, l) -> y.set("returns." + id, l));
        try { y.save(new File(getDataFolder(), "data.yml")); }
        catch (IOException ex) { getLogger().warning("Не удалось сохранить: " + ex.getMessage()); }
    }

    private void loadData() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "data.yml"));
        stage = Stage.valueOf(y.getString("stage", "IDLE"));
        portalAt = y.getLong("portalAt");
        center = y.getLocation("center");
        craterLayer = y.getInt("craterLayer");
        eritsLeft = y.getInt("erits");
        eritonsLeft = y.getInt("eritons");
        y.getStringList("rifts").forEach(s -> rifts.add(Rift.load(s)));
        y.getStringList("beacons").forEach(s -> beacons.add(Rift.load(s)));
        y.getStringList("mobs").forEach(s -> mobs.add(UUID.fromString(s)));
        var sec = y.getConfigurationSection("returns");
        if (sec != null) for (String k : sec.getKeys(false)) returns.put(UUID.fromString(k), sec.getLocation(k));
    }

    private void broadcast(String msg, NamedTextColor color) {
        Bukkit.broadcast(Component.text(msg, color));
    }

    private void title(String a, String b) {
        Title t = Title.title(Component.text(a, NamedTextColor.DARK_PURPLE), Component.text(b, NamedTextColor.GRAY));
        Bukkit.getOnlinePlayers().forEach(p -> p.showTitle(t));
    }
}
