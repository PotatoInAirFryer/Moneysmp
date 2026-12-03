package me.moneysmp;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

final class Commands implements CommandExecutor {
    private final MoneySMP plugin;

    Commands(MoneySMP plugin) { this.plugin = plugin; }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("bal") || a.length == 0) {
            Arrays.stream(Teams.Team.values())
                    .sorted(Comparator.comparingLong((Teams.Team t) -> plugin.teams.money(t)).reversed())
                    .forEach(t -> MoneySMP.msg(s, t.title + "&f: &a$" + plugin.teams.money(t)));
            MoneySMP.msg(s, "Random event: " + plugin.random.status());
            return true;
        }
        if (!s.hasPermission("moneysmp.admin")) {
            MoneySMP.msg(s, "No permission.");
            return true;
        }
        try {
            switch (a[0].toLowerCase()) {
                case "join" -> {
                    if (a.length != 4) return false;
                    Player online = Bukkit.getPlayerExact(a[1]);
                    OfflinePlayer who = online != null ? online : Bukkit.getOfflinePlayerIfCached(a[1]);
                    String tier = a[3].toUpperCase();
                    if (who == null || !List.of("S", "A", "B", "C", "D", "F").contains(tier)) {
                        MoneySMP.msg(s, "Unknown player or tier (S A B C D F).");
                        return true;
                    }
                    plugin.teams.join(who.getUniqueId(), team(a[2]), tier);
                    MoneySMP.msg(s, who.getName() + " joined " + team(a[2]).title + " &f(" + tier + " tier)");
                }
                case "money" -> {
                    if (a.length != 3) return false;
                    plugin.teams.pay(team(a[1]), Long.parseLong(a[2]));
                }
                case "place" -> {
                    List<Long> prizes = plugin.getConfig().getLongList("placement-prizes");
                    List<Teams.Team> order = Arrays.stream(a).skip(1).map(Commands::team).toList();
                    if (order.isEmpty() || new HashSet<>(order).size() != order.size()) return false;
                    for (int i = 0; i < order.size() && i < prizes.size(); i++) {
                        plugin.teams.pay(order.get(i), prizes.get(i));
                        MoneySMP.broadcast((i + 1) + ". " + order.get(i).title + " &a+$" + prizes.get(i));
                    }
                }
                case "event" -> {
                    if (a.length != 2) return false;
                    if (a[1].equalsIgnoreCase("stop")) plugin.random.stop();
                    else plugin.random.start(RandomEvents.Type.valueOf(a[1].toUpperCase()));
                }
                case "start" -> {
                    if (a.length != 2) return false;
                    String error = plugin.games.start(Games.Type.valueOf(a[1].toUpperCase()));
                    if (error != null) MoneySMP.msg(s, error);
                }
                case "stop" -> plugin.games.stop();
                case "setpoint", "setexit", "seteggspawn" -> {
                    if (!(s instanceof Player p)) return false;
                    String sub = a[0].toLowerCase();
                    String path = sub.substring(3);
                    if (sub.equals("setpoint")) {
                        if (a.length != 2 || !Games.POINTS.contains(a[1].toUpperCase())) return false;
                        path = "point." + a[1].toUpperCase();
                    }
                    plugin.teams.data.set(path, p.getLocation());
                    plugin.teams.save();
                    MoneySMP.msg(s, "Saved.");
                }
                default -> { return false; }
            }
        } catch (IllegalArgumentException e) {
            MoneySMP.msg(s, "Unknown name or number. Check the README.");
        }
        return true;
    }

    private static Teams.Team team(String name) { return Teams.Team.valueOf(name.toUpperCase()); }
}
