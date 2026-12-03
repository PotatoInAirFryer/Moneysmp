package me.moneysmp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class MoneySMP extends JavaPlugin {
    Teams teams;
    RandomEvents random;
    Games games;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        teams = new Teams(this);
        random = new RandomEvents(this);
        games = new Games(this);
        Commands commands = new Commands(this);
        getCommand("msmp").setExecutor(commands);
        getCommand("bal").setExecutor(commands);
        for (var listener : new org.bukkit.event.Listener[]{teams, random, games}) {
            getServer().getPluginManager().registerEvents(listener, this);
        }
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            games.tick();
            random.tick();
        }, 20L, 20L);
    }

    @Override
    public void onDisable() {
        if (games != null) games.stop();
        if (random != null) random.stop();
        if (teams != null) teams.save();
    }

    static Component text(String s) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(s);
    }

    static void msg(CommandSender to, String s) {
        to.sendMessage(text("&6[Money SMP] &f" + s));
    }

    static void broadcast(String s) {
        Bukkit.broadcast(text("&6&l[Money SMP] &e" + s));
    }
}
