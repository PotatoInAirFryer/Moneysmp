package me.moneysmp;

import org.bukkit.*;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.*;

/** Control points, capture the flag, egg escape, hardcore and titans. */
final class Games implements Listener {
    enum Type { CONTROL, CTF, EGGS, HARDCORE, TITANS }

    static final List<String> POINTS = List.of("A", "B", "C", "D", "E", "F");

    /** A flag or an egg: either standing in the world or carried by a player. */
    private static final class Objective {
        final Location home;
        Location at;
        ArmorStand stand;
        UUID carrier;
        int hits, droppedFor, carriedFor, wait;
        Objective(Location home) {
            this.home = home;
            this.at = home;
        }
    }

    private final MoneySMP plugin;
    private Type active;
    private int elapsed;
    private final List<String> order = new ArrayList<>();
    private final Map<String, Integer> progress = new HashMap<>();
    private final Map<String, Teams.Team> holder = new HashMap<>();
    private final Set<String> open = new HashSet<>();
    private final List<Objective> objectives = new ArrayList<>();
    private final List<Location> deliveries = new ArrayList<>();
    private final Map<Teams.Team, Integer> points = new EnumMap<>(Teams.Team.class);
    private final Map<UUID, Teams.Team> targets = new HashMap<>();
    private final Set<Teams.Team> wiped = new HashSet<>();
    private int round, breakLeft, hunted, fallen;
    private double oldBorder;

    Games(MoneySMP plugin) { this.plugin = plugin; }

    boolean hardcore() { return active == Type.HARDCORE; }

    boolean deathsCost() { return active == Type.CONTROL || active == Type.EGGS; }

    boolean canHit(Player attacker, Player victim) {
        if (active != Type.TITANS) return true;
        Teams.Team target = targets.get(attacker.getUniqueId());
        if (target != null) return plugin.teams.team(victim.getUniqueId()) == target;
        return targets.containsKey(victim.getUniqueId());
    }

    String start(Type type) {
        if (active != null) return "A game is already running. /msmp stop";
        Map<String, Location> locations = new HashMap<>();
        for (String p : POINTS) locations.put(p, plugin.teams.data.getLocation("point." + p));
        if ((type == Type.CONTROL || type == Type.CTF) && locations.containsValue(null)) {
            return "Set all six points first: /msmp setpoint <A-F>";
        }
        if (type == Type.EGGS && (exit() == null || plugin.teams.data.getLocation("eggspawn") == null)) {
            return "Set /msmp setexit and /msmp seteggspawn first.";
        }
        reset();
        active = type;
        order.addAll(POINTS);
        Collections.shuffle(order);
        switch (type) {
            case CONTROL -> {
                openPoints();
            }
            case CTF -> flags();
            case EGGS -> eggs();
            case HARDCORE -> {
                World w = Bukkit.getWorlds().get(0);
                oldBorder = w.getWorldBorder().getSize();
                Location centre = Optional.ofNullable(exit()).orElse(w.getSpawnLocation());
                w.getWorldBorder().setCenter(centre);
                w.getWorldBorder().setSize(plugin.getConfig().getDouble("hardcore-border"));
                w.getWorldBorder().changeSize(10, 20L * 600);
            }
            case TITANS -> {
                if (!titans()) {
                    active = null;
                    return "Titans needs an online F tier on at least one team, with other teams online.";
                }
            }
        }
        MoneySMP.broadcast("&l" + type + "&e has started!");
        return null;
    }

    void stop() {
        if (active == null) return;
        Type ended = active;
        active = null;
        objectives.forEach(this::remove);
        if (ended == Type.HARDCORE) Bukkit.getWorlds().get(0).getWorldBorder().setSize(oldBorder);
        for (Player p : Bukkit.getOnlinePlayers()) {
            revive(p);
            if (targets.containsKey(p.getUniqueId())) buffs(p, false);
        }
        plugin.teams.save();
        MoneySMP.broadcast(ended + " is over.");
        reset();
    }

    private void reset() {
        elapsed = round = breakLeft = hunted = fallen = 0;
        order.clear();
        progress.clear();
        holder.clear();
        open.clear();
        objectives.clear();
        deliveries.clear();
        points.clear();
        targets.clear();
        wiped.clear();
    }

    void tick() {
        if (active == null) return;
        elapsed++;
        switch (active) {
            case CONTROL -> tickControl();
            case CTF -> {
                tickObjectives();
                if (objectives.isEmpty()) nextRound(3, this::flags);
            }
            case EGGS -> {
                tickObjectives();
                if (objectives.isEmpty()) nextRound(5, this::eggs);
            }
            case HARDCORE -> { if (elapsed >= 600) stop(); }
            case TITANS -> { if (elapsed >= 45 * 60) endTitans(); }
        }
    }

    private void nextRound(int rounds, Runnable begin) {
        if (round + 1 >= rounds) {
            stop();
        } else if (breakLeft == 0) {
            breakLeft = 180;
            MoneySMP.broadcast("Round over. 3 minute break.");
        } else if (--breakLeft == 0) {
            round++;
            begin.run();
        }
    }

    // Control points: three rounds of two.
    private void openPoints() {
        for (String p : order.subList(round * 2, round * 2 + 2)) {
            open.add(p);
            MoneySMP.broadcast("Control point " + p + " is open at " + coords(point(p)));
        }
    }

    private void tickControl() {
        if (open.isEmpty()) {
            nextRound(3, this::openPoints);
            return;
        }
        int needed = plugin.getConfig().getInt("capture-seconds");
        for (String name : new ArrayList<>(open)) {
            Location l = point(name);
            Set<Teams.Team> inside = new HashSet<>();
            List<Player> players = new ArrayList<>();
            for (Player p : l.getWorld().getPlayers()) {
                Teams.Team t = plugin.teams.team(p.getUniqueId());
                if (t != null && alive(p) && p.getLocation().distanceSquared(l) <= 25) {
                    inside.add(t);
                    players.add(p);
                }
            }
            if (inside.size() != 1) continue;
            Teams.Team team = inside.iterator().next();
            if (holder.put(name, team) != team) progress.put(name, 0);
            int done = progress.merge(name, 1, Integer::sum);
            players.forEach(p -> p.sendActionBar(MoneySMP.text("&ePoint " + name + ": " + done + "/" + needed)));
            if (done >= needed) {
                open.remove(name);
                plugin.teams.pay(team, 75);
                MoneySMP.broadcast(team.title + " &ecaptured point " + name + " &a(+$75)");
            }
        }
    }

    // Capture the flag: flags at three points, delivered to the other three.
    private void flags() {
        Collections.shuffle(order);
        deliveries.clear();
        for (int i = 0; i < 3; i++) {
            Objective o = new Objective(point(order.get(i)));
            objectives.add(o);
            spawn(o);
            deliveries.add(point(order.get(i + 3)));
            MoneySMP.broadcast("Flag at " + coords(o.home) + ", deliver to " + coords(point(order.get(i + 3))));
        }
    }

    // Egg escape: five rounds of two eggs, scattered around the egg spawn.
    private void eggs() {
        Location centre = plugin.teams.data.getLocation("eggspawn");
        int range = plugin.getConfig().getInt("egg-range");
        Random r = new Random();
        for (int i = 0; i < 2; i++) {
            Location l = centre.clone().add(r.nextInt(range * 2 + 1) - range, 0, r.nextInt(range * 2 + 1) - range);
            l.setY(l.getWorld().getHighestBlockYAt(l) + 1);
            Objective o = new Objective(l);
            objectives.add(o);
            spawn(o);
            MoneySMP.broadcast("Dragon egg at " + coords(l) + "! Escape at " + coords(exit()));
        }
    }

    private void spawn(Objective o) {
        o.at.getWorld().addPluginChunkTicket(o.at.getBlockX() >> 4, o.at.getBlockZ() >> 4, plugin);
        o.stand = o.at.getWorld().spawn(o.at, ArmorStand.class, s -> {
            s.setPersistent(false);
            s.setInvulnerable(true);
            s.setInvisible(true);
            s.setGravity(false);
            s.setGlowing(true);
            s.getEquipment().setItem(EquipmentSlot.HEAD,
                    new ItemStack(active == Type.EGGS ? Material.DRAGON_EGG : Material.RED_BANNER));
        });
    }

    private void remove(Objective o) {
        if (o.stand != null) {
            o.stand.remove();
            o.stand = null;
            o.at.getWorld().removePluginChunkTicket(o.at.getBlockX() >> 4, o.at.getBlockZ() >> 4, plugin);
        }
        if (o.carrier != null) {
            Player p = Bukkit.getPlayer(o.carrier);
            if (p != null) {
                p.removePotionEffect(PotionEffectType.GLOWING);
                p.removePotionEffect(PotionEffectType.SLOWNESS);
            }
            o.carrier = null;
        }
    }

    private void drop(Objective o, Location where) {
        remove(o);
        // Never leave an objective in the void.
        o.at = where.getY() < where.getWorld().getMinHeight() ? o.home : where.clone();
        o.droppedFor = 0;
        o.wait = 10;
        spawn(o);
        MoneySMP.broadcast((active == Type.EGGS ? "Egg" : "Flag") + " dropped at " + coords(o.at));
    }

    private Objective carried(UUID id) {
        return objectives.stream().filter(o -> id.equals(o.carrier)).findFirst().orElse(null);
    }

    private void tickObjectives() {
        for (Objective o : new ArrayList<>(objectives)) {
            if (o.carrier == null) {
                if (o.wait > 0) o.wait--;
                if (o.stand == null || !o.stand.isValid()) spawn(o);
                if (!o.at.equals(o.home) && ++o.droppedFor >= 60) {
                    remove(o);
                    o.at = o.home;
                    spawn(o);
                }
                continue;
            }
            Player p = Bukkit.getPlayer(o.carrier);
            if (p == null || !alive(p)) continue;
            o.carriedFor++;
            // Re-applied each second because a random event ending can clear them.
            p.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, PotionEffect.INFINITE_DURATION, 0));
            if (active == Type.EGGS) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, PotionEffect.INFINITE_DURATION, 1));
            }
            if (active == Type.CTF) {
                if (deliveries.stream().anyMatch(d -> near(p, d))) score(o, p, 75);
            } else if (near(p, exit())) {
                String tier = plugin.teams.tier(p.getUniqueId());
                long bonus = tier.equals("S") || tier.equals("A") ? 40 : tier.equals("B") || tier.equals("C") ? 20 : 0;
                score(o, p, 75 + bonus);
                p.setGameMode(GameMode.SPECTATOR);
                markOut(p.getUniqueId(), true);
            } else if (o.carriedFor >= 150) {
                MoneySMP.broadcast(p.getName() + " ran out of time. The egg goes back.");
                remove(o);
                o.at = o.home;
                spawn(o);
            }
        }
    }

    private void score(Objective o, Player p, long amount) {
        Teams.Team t = plugin.teams.team(p.getUniqueId());
        remove(o);
        objectives.remove(o);
        plugin.teams.pay(t, amount);
        MoneySMP.broadcast(p.getName() + " delivered for " + t.title + " &a(+$" + amount + ")");
    }

    @EventHandler
    public void onGrab(PlayerInteractAtEntityEvent e) {
        for (Objective o : objectives) {
            if (o.stand == null || !o.stand.equals(e.getRightClicked())) continue;
            e.setCancelled(true);
            Player p = e.getPlayer();
            if (o.wait > 0 || !alive(p) || plugin.teams.team(p.getUniqueId()) == null
                    || carried(p.getUniqueId()) != null || p.isInsideVehicle()
                    || p.getWorld().getEnvironment() != World.Environment.NORMAL) return;
            remove(o);
            o.carrier = p.getUniqueId();
            o.hits = o.carriedFor = 0;
            p.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, PotionEffect.INFINITE_DURATION, 0));
            if (active == Type.EGGS) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, PotionEffect.INFINITE_DURATION, 1));
            }
            MoneySMP.broadcast(p.getName() + " picked up " + (active == Type.EGGS ? "a dragon egg!" : "a flag!"));
            return;
        }
    }

    void onHit(Player victim) {
        Objective o = carried(victim.getUniqueId());
        if (o != null && active == Type.CTF && ++o.hits >= 3) drop(o, victim.getLocation());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Objective o = carried(e.getPlayer().getUniqueId());
        if (o != null) drop(o, e.getPlayer().getLocation());
        if (active != null) Bukkit.getScheduler().runTask(plugin, this::checkWipes);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent e) {
        if (carried(e.getPlayer().getUniqueId()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMount(EntityMountEvent e) {
        if (carried(e.getEntity().getUniqueId()) != null) e.setCancelled(true);
    }

    void onDeath(Player victim, Player killer) {
        Objective o = carried(victim.getUniqueId());
        if (o != null) drop(o, victim.getLocation());
        boolean titanVictim = targets.containsKey(victim.getUniqueId());
        if (active == Type.HARDCORE || (active == Type.TITANS && !titanVictim)) {
            markOut(victim.getUniqueId(), true);
            Bukkit.getScheduler().runTask(plugin, this::checkWipes);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (isOut(p.getUniqueId())) p.setGameMode(GameMode.SPECTATOR);
            plugin.random.apply(p);
            if (targets.containsKey(p.getUniqueId())) buffs(p, true);
        });
    }

    void onJoin(Player p) {
        if (active == null) revive(p);
        else if (isOut(p.getUniqueId())) p.setGameMode(GameMode.SPECTATOR);
    }

    private boolean isOut(UUID id) { return plugin.teams.data.getBoolean("out." + id); }

    private void markOut(UUID id, boolean out) {
        plugin.teams.data.set("out." + id, out ? true : null);
        plugin.teams.save();
    }

    private void revive(Player p) {
        if (!isOut(p.getUniqueId())) return;
        markOut(p.getUniqueId(), false);
        p.setGameMode(GameMode.SURVIVAL);
        p.teleport(p.getWorld().getSpawnLocation());
    }

    // Titans: each online F tier hunts the next team along.
    private boolean titans() {
        Map<Teams.Team, List<Player>> online = new EnumMap<>(Teams.Team.class);
        for (Player p : Bukkit.getOnlinePlayers()) {
            Teams.Team t = plugin.teams.team(p.getUniqueId());
            if (t != null) online.computeIfAbsent(t, k -> new ArrayList<>()).add(p);
        }
        List<Teams.Team> list = new ArrayList<>(online.keySet());
        if (list.size() < 2) return false;
        for (int i = 0; i < list.size(); i++) {
            Teams.Team prey = list.get((i + 1) % list.size());
            for (Player p : online.get(list.get(i))) {
                if (!plugin.teams.tier(p.getUniqueId()).equals("F")) continue;
                targets.put(p.getUniqueId(), prey);
                buffs(p, true);
                MoneySMP.broadcast(p.getName() + " is a TITAN hunting " + prey.title);
                break;
            }
        }
        return !targets.isEmpty();
    }

    private void buffs(Player p, boolean on) {
        Map<PotionEffectType, Integer> effects = Map.of(PotionEffectType.STRENGTH, 1,
                PotionEffectType.SPEED, 1, PotionEffectType.RESISTANCE, 2);
        effects.forEach((type, level) -> {
            if (on) p.addPotionEffect(new PotionEffect(type, PotionEffect.INFINITE_DURATION, level));
            else p.removePotionEffect(type);
        });
    }

    private List<Player> survivors(Teams.Team t) {
        return Bukkit.getOnlinePlayers().stream().<Player>map(p -> p)
                .filter(p -> plugin.teams.team(p.getUniqueId()) == t)
                .filter(p -> !targets.containsKey(p.getUniqueId()) && !isOut(p.getUniqueId()))
                .toList();
    }

    private void checkWipes() {
        if (active != Type.TITANS) return;
        for (var hunt : targets.entrySet()) {
            Teams.Team prey = hunt.getValue();
            if (wiped.contains(prey) || !survivors(prey).isEmpty()) continue;
            wiped.add(prey);
            Teams.Team hunters = plugin.teams.team(hunt.getKey());
            points.merge(hunters, Math.max(0, 6 - hunted++), Integer::sum);
            points.merge(prey, ++fallen, Integer::sum);
            MoneySMP.broadcast(prey.title + " &ehas been wiped out by " + hunters.title);
        }
        if (wiped.containsAll(targets.values())) endTitans();
    }

    private void endTitans() {
        for (Teams.Team t : new HashSet<>(targets.values())) {
            if (!wiped.contains(t)) points.merge(t, 6 + survivors(t).size(), Integer::sum);
        }
        points.entrySet().stream().sorted(Map.Entry.<Teams.Team, Integer>comparingByValue().reversed())
                .forEach(e -> MoneySMP.broadcast(e.getKey().title + "&e: " + e.getValue() + " points"));
        MoneySMP.broadcast("Pay placements with /msmp place <1st> <2nd> ...");
        stop();
    }

    private boolean alive(Player p) { return !p.isDead() && p.getGameMode() == GameMode.SURVIVAL; }

    private boolean near(Player p, Location l) {
        return p.getWorld().equals(l.getWorld()) && p.getLocation().distanceSquared(l) <= 16;
    }

    private Location point(String name) { return plugin.teams.data.getLocation("point." + name); }

    private Location exit() { return plugin.teams.data.getLocation("exit"); }

    private static String coords(Location l) {
        return "X " + l.getBlockX() + " Y " + l.getBlockY() + " Z " + l.getBlockZ();
    }
}
