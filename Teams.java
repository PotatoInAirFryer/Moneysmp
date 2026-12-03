package me.moneysmp;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.File;
import java.io.IOException;
import java.util.UUID;

/** Teams, tiers, team money and kill money. */
final class Teams implements Listener {
    enum Team {
        PINK_HEARTS("&dPink Hearts"), RED_JOKERS("&cRed Jokers"), BLUE_DIAMONDS("&9Blue Diamonds"),
        PURPLE_ACES("&5Purple Aces"), YELLOW_SPADES("&eYellow Spades"), GREEN_CLUBS("&aGreen Clubs");

        final String title;
        Team(String title) { this.title = title; }
    }

    private final MoneySMP plugin;
    private final File file;
    final YamlConfiguration data;

    Teams(MoneySMP plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "data.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
    }

    void join(UUID id, Team team, String tier) {
        data.set("players." + id + ".team", team.name());
        data.set("players." + id + ".tier", tier);
        save();
    }

    Team team(UUID id) {
        String name = data.getString("players." + id + ".team");
        return name == null ? null : Team.valueOf(name);
    }

    String tier(UUID id) {
        return data.getString("players." + id + ".tier", "F");
    }

    long money(Team t) {
        return data.getLong("money." + t.name());
    }

    void pay(Team t, long amount) {
        data.set("money." + t.name(), money(t) + amount);
        save();
    }

    long killValue(UUID victim) {
        String path = plugin.random.is(RandomEvents.Type.OPPOSITE_DAY) ? "opposite-values." : "kill-values.";
        long value = plugin.getConfig().getLong(path + tier(victim));
        if (plugin.random.is(RandomEvents.Type.DOUBLE_DOUGH) || plugin.games.hardcore()) value *= 2;
        return value;
    }

    void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save data.yml: " + e.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        var source = e.getDamager();
        if (source instanceof Projectile pr && pr.getShooter() instanceof Player shooter) source = shooter;
        if (!(source instanceof Player attacker) || attacker.equals(victim)) return;
        Team a = team(attacker.getUniqueId());
        if ((a != null && a == team(victim.getUniqueId())) || !plugin.games.canHit(attacker, victim)) {
            e.setCancelled(true);
            return;
        }
        plugin.games.onHit(victim);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        Player killer = victim.getKiller();
        Team lost = team(victim.getUniqueId());
        if (lost != null) {
            Team won = killer == null ? null : team(killer.getUniqueId());
            long value = killValue(victim.getUniqueId());
            if (won != null && won != lost) {
                pay(won, value);
                pay(lost, -value);
                MoneySMP.broadcast(killer.getName() + " eliminated " + victim.getName() + " &a(+$" + value + ")");
            } else if (plugin.games.deathsCost()) {
                pay(lost, -value);
                MoneySMP.broadcast(victim.getName() + " died &c(-$" + value + ")");
            }
        }
        plugin.games.onDeath(victim, killer);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        plugin.random.clear(p);
        plugin.random.apply(p);
        plugin.games.onJoin(p);
    }
}
