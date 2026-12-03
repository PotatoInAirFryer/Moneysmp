package me.moneysmp;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.concurrent.ThreadLocalRandom;

/** The server-wide random events. */
final class RandomEvents implements Listener {
    enum Type {
        DOUBLE_DOUGH("Kill money is doubled"), MINERS_HAVEN("Ore drops are doubled"),
        FORBIDDEN_FRUIT("Everyone gets 3 golden apples"), VULNERABLE("You only have 7.5 hearts"),
        HEALTHY("+3 hearts"), EXHAUSTED("Slowness and slower attacks"), ULTRA_HARDCORE("No natural regeneration"),
        SHIELDLESS("Shields are disabled"), SHOPPING_SPREE("Hero of the Village"), STUBBY_ARMS("Shorter reach"),
        STUBBY_LEGS("Double fall damage"), GLOW_AND_BEHOLD("Everyone glows"), STARVATION("Everyone is hungry"),
        OPPOSITE_DAY("Kill values are reversed"), QUICK_MATH("Fastest answer in chat earns $2");

        final String info;
        Type(String info) { this.info = info; }
    }

    private final MoneySMP plugin;
    private final NamespacedKey key;
    private Type active;
    private int secondsLeft;
    private int idle;
    private Integer answer;

    RandomEvents(MoneySMP plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "event");
    }

    boolean is(Type t) { return active == t; }

    String status() { return active == null ? "none" : active.name().toLowerCase() + " (" + secondsLeft + "s)"; }

    void tick() {
        if (active == null) {
            int every = plugin.getConfig().getInt("random-events.interval-minutes") * 60;
            if (every > 0 && !Bukkit.getOnlinePlayers().isEmpty() && ++idle >= every) {
                start(Type.values()[ThreadLocalRandom.current().nextInt(Type.values().length)]);
            }
            return;
        }
        if (active == Type.SHIELDLESS) Bukkit.getOnlinePlayers().forEach(p -> p.setCooldown(Material.SHIELD, 40));
        if (active == Type.QUICK_MATH && secondsLeft % 60 == 0) ask();
        if (--secondsLeft <= 0) stop();
    }

    void start(Type type) {
        stop();
        active = type;
        idle = 0;
        int minutes = type == Type.SHOPPING_SPREE ? 20 : plugin.getConfig().getInt("random-events.duration-minutes");
        secondsLeft = Math.max(1, minutes) * 60;
        MoneySMP.broadcast("&l" + type.name().replace('_', ' ') + "&e - " + type.info);
        for (Player p : Bukkit.getOnlinePlayers()) {
            apply(p);
            if (type == Type.FORBIDDEN_FRUIT) p.getInventory().addItem(new ItemStack(Material.GOLDEN_APPLE, 3));
        }
        if (type == Type.QUICK_MATH) ask();
    }

    void stop() {
        if (active == null) return;
        MoneySMP.broadcast(active.name().replace('_', ' ') + " is over.");
        active = null;
        answer = null;
        Bukkit.getOnlinePlayers().forEach(this::clear);
    }

    private void ask() {
        int a = ThreadLocalRandom.current().nextInt(10, 100);
        int b = ThreadLocalRandom.current().nextInt(2, 13);
        answer = a * b;
        MoneySMP.broadcast("Quick Math: " + a + " x " + b);
    }

    void apply(Player p) {
        if (active == null) return;
        switch (active) {
            case VULNERABLE -> modify(p, Attribute.MAX_HEALTH, -5);
            case HEALTHY -> modify(p, Attribute.MAX_HEALTH, 6);
            case EXHAUSTED -> {
                effect(p, PotionEffectType.SLOWNESS);
                modify(p, Attribute.ATTACK_SPEED, -0.25);
            }
            case STUBBY_ARMS -> {
                modify(p, Attribute.BLOCK_INTERACTION_RANGE, -1);
                modify(p, Attribute.ENTITY_INTERACTION_RANGE, -1);
            }
            case SHOPPING_SPREE -> effect(p, PotionEffectType.HERO_OF_THE_VILLAGE);
            case GLOW_AND_BEHOLD -> effect(p, PotionEffectType.GLOWING);
            case STARVATION -> effect(p, PotionEffectType.HUNGER);
            default -> { }
        }
    }

    /** Removes anything an event added, including leftovers from before a relog. */
    void clear(Player p) {
        for (Attribute a : new Attribute[]{Attribute.MAX_HEALTH, Attribute.ATTACK_SPEED,
                Attribute.BLOCK_INTERACTION_RANGE, Attribute.ENTITY_INTERACTION_RANGE}) {
            var instance = p.getAttribute(a);
            if (instance != null) instance.removeModifier(key);
        }
        for (PotionEffectType t : new PotionEffectType[]{PotionEffectType.SLOWNESS,
                PotionEffectType.HERO_OF_THE_VILLAGE, PotionEffectType.GLOWING, PotionEffectType.HUNGER}) {
            var current = p.getPotionEffect(t);
            if (current != null && current.isInfinite()) p.removePotionEffect(t);
        }
    }

    private void modify(Player p, Attribute attribute, double amount) {
        var instance = p.getAttribute(attribute);
        if (instance == null) return;
        instance.removeModifier(key);
        instance.addTransientModifier(new AttributeModifier(key, amount, AttributeModifier.Operation.ADD_NUMBER));
        if (attribute == Attribute.MAX_HEALTH && p.getHealth() > instance.getValue()) p.setHealth(instance.getValue());
    }

    private void effect(Player p, PotionEffectType type) {
        p.addPotionEffect(new PotionEffect(type, PotionEffect.INFINITE_DURATION, 0));
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrops(BlockDropItemEvent e) {
        Material block = e.getBlockState().getType();
        if (active != Type.MINERS_HAVEN || !(block.name().endsWith("_ORE") || block == Material.ANCIENT_DEBRIS)) return;
        for (var item : e.getItems()) {
            ItemStack stack = item.getItemStack();
            // Skip drops that are the block itself, or placing and re-mining would duplicate it.
            if (stack.getType() == block) continue;
            stack.setAmount(Math.min(stack.getMaxStackSize(), stack.getAmount() * 2));
            item.setItemStack(stack);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onRegen(EntityRegainHealthEvent e) {
        if (active == Type.ULTRA_HARDCORE && e.getEntity() instanceof Player
                && e.getRegainReason() == EntityRegainHealthEvent.RegainReason.SATIATED) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (active == Type.STUBBY_LEGS && e.getEntity() instanceof Player
                && e.getCause() == EntityDamageEvent.DamageCause.FALL) e.setDamage(e.getDamage() * 2);
    }

    @EventHandler(ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        String said = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            var team = plugin.teams.team(p.getUniqueId());
            if (answer != null && team != null && said.equals(answer.toString())) {
                answer = null;
                plugin.teams.pay(team, 2);
                MoneySMP.broadcast(p.getName() + " solved it &a(+$2)");
            }
        });
    }
}
