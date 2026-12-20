package com.practice;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

public class PracticePlugin extends JavaPlugin implements Listener {
    public static PracticePlugin I;
    public Stats stats;
    public Duels duels;
    public KitEditor editor;
    public Location lobby;

    @Override
    public void onEnable() {
        I = this;
        saveDefaultConfig();
        lobby = getConfig().getLocation("lobby");
        stats = new Stats(this);
        editor = new KitEditor(this);
        duels = new Duels(this);
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(duels, this);
        Bukkit.getPluginManager().registerEvents(editor, this);
        Cmds c = new Cmds(this);
        for (String n : List.of("duel", "queue", "leave", "kiteditor", "stats", "leaderboard", "arena", "setlobby", "lobby")) {
            getCommand(n).setExecutor(c);
        }
        for (Player p : Bukkit.getOnlinePlayers()) toLobby(p);
        getLogger().info("PracticeCore enabled with " + Kits.ALL.size() + " kits.");
    }

    @Override
    public void onDisable() {
        if (duels != null) duels.shutdown();
        if (stats != null) stats.save();
        if (editor != null) editor.save();
    }

    public void setLobby(Location l) {
        lobby = l;
        getConfig().set("lobby", l);
        saveConfig();
    }

    public void toLobby(Player p) {
        p.setGameMode(GameMode.ADVENTURE);
        p.getActivePotionEffects().forEach(x -> p.removePotionEffect(x.getType()));
        p.setHealth(20);
        p.setFoodLevel(20);
        p.setFireTicks(0);
        p.setFallDistance(0);
        p.setMaximumNoDamageTicks(20);
        p.setVelocity(new Vector());
        if (lobby != null && lobby.getWorld() != null) p.teleport(lobby);
        lobbyItems(p);
    }

    public void lobbyItems(Player p) {
        p.getInventory().clear();
        p.getInventory().setItem(0, Kits.item(Material.IRON_SWORD, 1, "§aUnranked Queue"));
        p.getInventory().setItem(1, Kits.item(Material.DIAMOND_SWORD, 1, "§bRanked Queue"));
        p.getInventory().setItem(4, Kits.item(Material.BOOK, 1, "§eKit Editor"));
        if (duels.isQueued(p)) p.getInventory().setItem(8, Kits.item(Material.RED_DYE, 1, "§cLeave Queue"));
        p.getInventory().setHeldItemSlot(0);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        stats.name(e.getPlayer());
        toLobby(e.getPlayer());
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        if (duels.inMatch(p)) return;
        ItemStack it = e.getItem();
        if (it == null) return;
        switch (it.getType()) {
            case IRON_SWORD -> { e.setCancelled(true); duels.openQueue(p, false); }
            case DIAMOND_SWORD -> { e.setCancelled(true); duels.openQueue(p, true); }
            case BOOK -> { e.setCancelled(true); editor.openPick(p); }
            case RED_DYE -> { e.setCancelled(true); duels.leave(p); }
            default -> { }
        }
    }
}

class Kit {
    public final String name;
    public final Material icon;
    public boolean build, noDamage, combo;
    /** boots, leggings, chestplate, helmet */
    public final ItemStack[] armor = new ItemStack[4];
    /** default inventory slot -> item (0-8 = hotbar, 9-35 = inventory) */
    public final Map<Integer, ItemStack> items = new LinkedHashMap<>();

    public Kit(String name, Material icon) {
        this.name = name;
        this.icon = icon;
    }
}

/** Marks our GUIs so we can recognise them in events. */
class Menu implements InventoryHolder {
    public final String type; // queue | editpick | editor
    public Kit kit;
    public boolean ranked;
    public final List<Kit> kits = new ArrayList<>();
    public Inventory inv;

    public Menu(String type) {
        this.type = type;
    }

    @Override
    public Inventory getInventory() {
        return inv;
    }
}

class Kits {
    public static final Map<String, Kit> ALL = new LinkedHashMap<>();

    public static ItemStack item(Material m, int amt, String name) {
        ItemStack s = new ItemStack(m, amt);
        ItemMeta mt = s.getItemMeta();
        if (name != null) mt.setDisplayName(name);
        s.setItemMeta(mt);
        return s;
    }

    public static ItemStack icon(Material m, String name, List<String> lore) {
        ItemStack s = item(m, 1, name);
        ItemMeta mt = s.getItemMeta();
        mt.setLore(lore);
        s.setItemMeta(mt);
        return s;
    }

    static ItemStack ench(ItemStack s, Enchantment e, int lvl) {
        s.addUnsafeEnchantment(e, lvl);
        return s;
    }

    static ItemStack pot(Material m, PotionType t, String name) {
        ItemStack s = new ItemStack(m);
        PotionMeta pm = (PotionMeta) s.getItemMeta();
        pm.setBasePotionType(t);
        pm.setDisplayName(name);
        s.setItemMeta(pm);
        return s;
    }

    static void armor(Kit k, Material boots, Material legs, Material chest, Material helm, int prot) {
        Material[] ms = {boots, legs, chest, helm};
        for (int i = 0; i < 4; i++) {
            ItemStack s = item(ms[i], 1, null);
            ench(s, Enchantment.PROTECTION, prot);
            ench(s, Enchantment.UNBREAKING, 3);
            k.armor[i] = s;
        }
    }

    static void diamond(Kit k, int prot) {
        armor(k, Material.DIAMOND_BOOTS, Material.DIAMOND_LEGGINGS, Material.DIAMOND_CHESTPLATE, Material.DIAMOND_HELMET, prot);
    }

    static {
        // ---- NoDebuff ----
        Kit nd = new Kit("NoDebuff", Material.SPLASH_POTION);
        diamond(nd, 4);
        nd.items.put(0, ench(item(Material.DIAMOND_SWORD, 1, "§bNoDebuff Sword"), Enchantment.SHARPNESS, 2));
        nd.items.put(1, item(Material.ENDER_PEARL, 16, "§5Ender Pearl"));
        for (int i = 2; i < 36; i++) nd.items.put(i, pot(Material.SPLASH_POTION, PotionType.STRONG_HEALING, "§cHealth Potion"));
        nd.items.put(2, pot(Material.POTION, PotionType.STRONG_SWIFTNESS, "§bSpeed II"));
        nd.items.put(3, pot(Material.POTION, PotionType.STRONG_SWIFTNESS, "§bSpeed II"));
        nd.items.put(8, item(Material.COOKED_BEEF, 64, "§6Steak"));
        ALL.put(nd.name, nd);

        // ---- Gapple ----
        Kit gp = new Kit("Gapple", Material.GOLDEN_APPLE);
        diamond(gp, 3);
        gp.items.put(0, ench(item(Material.DIAMOND_SWORD, 1, "§6Gapple Sword"), Enchantment.SHARPNESS, 2));
        gp.items.put(1, item(Material.GOLDEN_APPLE, 16, "§6Golden Apple"));
        gp.items.put(2, item(Material.ENDER_PEARL, 4, "§5Ender Pearl"));
        gp.items.put(8, item(Material.COOKED_BEEF, 64, "§6Steak"));
        ALL.put(gp.name, gp);

        // ---- Classic (builds allowed) ----
        Kit cl = new Kit("Classic", Material.BOW);
        cl.build = true;
        armor(cl, Material.IRON_BOOTS, Material.IRON_LEGGINGS, Material.IRON_CHESTPLATE, Material.IRON_HELMET, 1);
        cl.items.put(0, item(Material.IRON_SWORD, 1, "§fClassic Sword"));
        cl.items.put(1, ench(item(Material.BOW, 1, "§fClassic Bow"), Enchantment.POWER, 1));
        cl.items.put(2, item(Material.FISHING_ROD, 1, "§fRod"));
        cl.items.put(3, item(Material.GOLDEN_APPLE, 4, "§6Golden Apple"));
        cl.items.put(4, item(Material.OAK_PLANKS, 64, "§eBlocks"));
        cl.items.put(5, item(Material.OAK_PLANKS, 64, "§eBlocks"));
        cl.items.put(8, item(Material.ARROW, 16, "§fArrows"));
        ALL.put(cl.name, cl);

        // ---- Combo (no hit delay) ----
        Kit cb = new Kit("Combo", Material.ENCHANTED_GOLDEN_APPLE);
        cb.combo = true;
        diamond(cb, 4);
        cb.items.put(0, ench(item(Material.DIAMOND_SWORD, 1, "§dCombo Sword"), Enchantment.SHARPNESS, 3));
        cb.items.put(1, item(Material.GOLDEN_APPLE, 64, "§6Golden Apple"));
        cb.items.put(8, item(Material.COOKED_BEEF, 64, "§6Steak"));
        ALL.put(cb.name, cb);

        // ---- Sumo (knock the opponent off the platform) ----
        Kit su = new Kit("Sumo", Material.LEAD);
        su.noDamage = true;
        ALL.put(su.name, su);
    }

    public static Kit find(String n) {
        for (Kit k : ALL.values()) if (k.name.equalsIgnoreCase(n)) return k;
        return null;
    }

    /** Gives a kit using the player's saved hotbar layout if they have one. */
    public static void give(Player p, Kit k) {
        PlayerInventory inv = p.getInventory();
        inv.clear();
        ItemStack[] a = new ItemStack[4];
        for (int i = 0; i < 4; i++) a[i] = k.armor[i] == null ? null : k.armor[i].clone();
        inv.setArmorContents(a);
        for (Map.Entry<Integer, ItemStack> e : PracticePlugin.I.editor.layout(p.getUniqueId(), k).entrySet()) {
            inv.setItem(e.getKey(), e.getValue().clone());
        }
        inv.setHeldItemSlot(0);
        p.updateInventory();
    }
}

class Stats {
    final File file;
    final YamlConfiguration c;

    public Stats(PracticePlugin pl) {
        pl.getDataFolder().mkdirs();
        file = new File(pl.getDataFolder(), "stats.yml");
        c = YamlConfiguration.loadConfiguration(file);
    }

    public void save() {
        try {
            c.save(file);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public void name(Player p) {
        c.set("n." + p.getUniqueId(), p.getName());
    }

    String path(UUID u, String k) {
        return "d." + u + "." + k;
    }

    public int elo(UUID u, String k) { return c.getInt(path(u, k) + ".elo", 1000); }
    public int wins(UUID u, String k) { return c.getInt(path(u, k) + ".w", 0); }
    public int losses(UUID u, String k) { return c.getInt(path(u, k) + ".l", 0); }

    /** Records a result. Returns the Elo change for the winner (0 if unranked). */
    public int record(UUID w, UUID l, String k, boolean ranked) {
        int d = 0;
        if (ranked) {
            int ew = elo(w, k), el = elo(l, k);
            double exp = 1.0 / (1 + Math.pow(10, (el - ew) / 400.0));
            d = Math.max(1, (int) Math.round(32 * (1 - exp)));
            c.set(path(w, k) + ".elo", ew + d);
            c.set(path(l, k) + ".elo", Math.max(0, el - d));
        }
        c.set(path(w, k) + ".w", wins(w, k) + 1);
        c.set(path(l, k) + ".l", losses(l, k) + 1);
        save();
        return d;
    }

    public List<Map.Entry<String, Integer>> top(String k, int n) {
        List<Map.Entry<String, Integer>> list = new ArrayList<>();
        ConfigurationSection s = c.getConfigurationSection("d");
        if (s != null) {
            for (String id : s.getKeys(false)) {
                if (!c.contains("d." + id + "." + k + ".elo")) continue;
                String name = c.getString("n." + id, null);
                if (name == null) {
                    try {
                        name = Bukkit.getOfflinePlayer(UUID.fromString(id)).getName();
                    } catch (Exception ignored) {
                    }
                }
                if (name == null) name = id.substring(0, 8);
                list.add(new AbstractMap.SimpleEntry<>(name, c.getInt("d." + id + "." + k + ".elo")));
            }
        }
        list.sort((a, b) -> b.getValue() - a.getValue());
        return list.size() > n ? list.subList(0, n) : list;
    }
}

/** Kit editor: players rearrange their kit items (hotbar / slotbar layout) and it is saved per player per kit. */
class KitEditor implements Listener {
    final PracticePlugin pl;
    final File file;
    final YamlConfiguration cfg;

    public KitEditor(PracticePlugin pl) {
        this.pl = pl;
        pl.getDataFolder().mkdirs();
        file = new File(pl.getDataFolder(), "layouts.yml");
        cfg = YamlConfiguration.loadConfiguration(file);
    }

    public void save() {
        try {
            cfg.save(file);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    // GUI rows 0-2 = player slots 9-35, GUI row 3 = hotbar (like the real inventory)
    static int toGui(int s) { return s < 9 ? s + 27 : s - 9; }
    static int fromGui(int g) { return g >= 27 ? g - 27 : g + 9; }

    public Map<Integer, ItemStack> layout(UUID id, Kit k) {
        Map<Integer, ItemStack> r = new HashMap<>();
        ConfigurationSection sec = cfg.getConfigurationSection(id + "." + k.name);
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                ItemStack it = sec.getItemStack(key);
                if (it != null) r.put(Integer.parseInt(key), it);
            }
            return r;
        }
        k.items.forEach((s, i) -> r.put(s, i.clone()));
        return r;
    }

    public void openPick(Player p) {
        Menu m = new Menu("editpick");
        m.inv = Bukkit.createInventory(m, 27, "§8Kit Editor - choose a kit");
        int slot = 10;
        for (Kit k : Kits.ALL.values()) {
            if (k.items.isEmpty()) continue;
            m.kits.add(k);
            m.inv.setItem(slot++, Kits.icon(k.icon, "§e" + k.name, List.of("§7Click to edit your hotbar layout")));
        }
        p.openInventory(m.inv);
    }

    public void openEditor(Player p, Kit k) {
        Menu m = new Menu("editor");
        m.kit = k;
        m.inv = Bukkit.createInventory(m, 45, "§8Edit kit: " + k.name);
        for (Map.Entry<Integer, ItemStack> e : layout(p.getUniqueId(), k).entrySet()) {
            m.inv.setItem(toGui(e.getKey()), e.getValue().clone());
        }
        ItemStack pane = Kits.item(Material.GRAY_STAINED_GLASS_PANE, 1, " ");
        for (int i = 36; i < 45; i++) m.inv.setItem(i, pane);
        m.inv.setItem(38, Kits.item(Material.LIME_CONCRETE, 1, "§a§lSave layout"));
        m.inv.setItem(40, Kits.item(Material.ORANGE_CONCRETE, 1, "§6Reset to default"));
        m.inv.setItem(42, Kits.item(Material.RED_CONCRETE, 1, "§cExit (don't save)"));
        p.openInventory(m.inv);
        p.sendMessage("§7Drag items to move them. Bottom row of the grid = your hotbar. Press §aSave§7 when done.");
    }

    void saveLayout(Player p, Menu m) {
        String base = p.getUniqueId() + "." + m.kit.name;
        cfg.set(base, null);
        for (int g = 0; g < 36; g++) {
            ItemStack it = m.inv.getItem(g);
            if (it != null && it.getType() != Material.AIR) cfg.set(base + "." + fromGui(g), it);
        }
        save();
        p.sendMessage("§aSaved your " + m.kit.name + " layout!");
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getInventory();
        if (!(top.getHolder() instanceof Menu m)) return;
        Player p = (Player) e.getWhoClicked();
        switch (m.type) {
            case "queue" -> {
                e.setCancelled(true);
                if (e.getClickedInventory() != top) return;
                int i = e.getSlot() - 10;
                if (i < 0 || i >= m.kits.size()) return;
                p.closeInventory();
                pl.duels.joinQueue(p, m.kits.get(i), m.ranked);
            }
            case "editpick" -> {
                e.setCancelled(true);
                if (e.getClickedInventory() != top) return;
                int i = e.getSlot() - 10;
                if (i < 0 || i >= m.kits.size()) return;
                openEditor(p, m.kits.get(i));
            }
            case "editor" -> {
                if (e.getClickedInventory() != top) {
                    e.setCancelled(true);
                    return;
                }
                int s = e.getRawSlot();
                if (s >= 36) {
                    e.setCancelled(true);
                    if (s == 38) {
                        if (e.getCursor() != null && e.getCursor().getType() != Material.AIR) {
                            p.sendMessage("§cPut the item you are holding down first.");
                            return;
                        }
                        saveLayout(p, m);
                        p.closeInventory();
                    } else if (s == 40) {
                        cfg.set(p.getUniqueId() + "." + m.kit.name, null);
                        save();
                        p.sendMessage("§6Layout reset to default.");
                        openEditor(p, m.kit);
                    } else if (s == 42) {
                        p.closeInventory();
                    }
                    return;
                }
                switch (e.getAction()) {
                    case PICKUP_ALL, PICKUP_HALF, PICKUP_SOME, PICKUP_ONE,
                         PLACE_ALL, PLACE_SOME, PLACE_ONE, SWAP_WITH_CURSOR -> { }
                    default -> e.setCancelled(true);
                }
            }
            default -> { }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof Menu m && m.type.equals("editor")) {
            Player p = (Player) e.getPlayer();
            p.setItemOnCursor(null);
            Bukkit.getScheduler().runTask(pl, () -> {
                if (p.isOnline() && !pl.duels.inMatch(p) && !(p.getOpenInventory().getTopInventory().getHolder() instanceof Menu)) {
                    pl.lobbyItems(p);
                }
            });
        }
    }
}

class Duels implements Listener {
    public static class Arena {
        public String name;
        public Location s1, s2;
        public boolean busy;

        boolean ready() {
            return s1 != null && s2 != null && s1.getWorld() != null && s2.getWorld() != null;
        }
    }

    public static class Match {
        Arena arena;
        Kit kit;
        boolean ranked, live, ended;
        UUID a, b;
        Set<Location> placed = new HashSet<>();
    }

    static class Req {
        UUID from;
        String kit;
        long time;
    }

    final PracticePlugin pl;
    final Map<String, Arena> arenas = new LinkedHashMap<>();
    final Map<UUID, Match> matches = new HashMap<>();
    final Map<String, LinkedList<UUID>> queues = new HashMap<>();
    final Map<UUID, String> queued = new HashMap<>();
    final Map<UUID, Req> requests = new HashMap<>();
    final File arenaFile;
    final Random rnd = new Random();

    public Duels(PracticePlugin pl) {
        this.pl = pl;
        pl.getDataFolder().mkdirs();
        arenaFile = new File(pl.getDataFolder(), "arenas.yml");
        YamlConfiguration ac = YamlConfiguration.loadConfiguration(arenaFile);
        for (String n : ac.getKeys(false)) {
            Arena a = new Arena();
            a.name = n;
            a.s1 = ac.getLocation(n + ".s1");
            a.s2 = ac.getLocation(n + ".s2");
            arenas.put(n.toLowerCase(), a);
        }
    }

    // ---------------- arenas ----------------
    void saveArenas() {
        YamlConfiguration ac = new YamlConfiguration();
        for (Arena a : arenas.values()) {
            ac.set(a.name + ".s1", a.s1);
            ac.set(a.name + ".s2", a.s2);
        }
        try {
            ac.save(arenaFile);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public boolean createArena(String n) {
        if (arenas.containsKey(n.toLowerCase())) return false;
        Arena a = new Arena();
        a.name = n;
        arenas.put(n.toLowerCase(), a);
        saveArenas();
        return true;
    }

    public boolean setSpawn(String n, int idx, Location l) {
        Arena a = arenas.get(n.toLowerCase());
        if (a == null) return false;
        if (idx == 1) a.s1 = l; else a.s2 = l;
        saveArenas();
        return true;
    }

    public boolean deleteArena(String n) {
        Arena a = arenas.get(n.toLowerCase());
        if (a == null || a.busy) return false;
        arenas.remove(n.toLowerCase());
        saveArenas();
        return true;
    }

    public Collection<Arena> allArenas() { return arenas.values(); }

    Arena freeArena() {
        List<Arena> free = new ArrayList<>();
        for (Arena a : arenas.values()) if (a.ready() && !a.busy) free.add(a);
        return free.isEmpty() ? null : free.get(rnd.nextInt(free.size()));
    }

    // ---------------- helpers ----------------
    public boolean inMatch(Player p) { return matches.containsKey(p.getUniqueId()); }
    public boolean isQueued(Player p) { return queued.containsKey(p.getUniqueId()); }

    UUID other(Match m, UUID u) { return u.equals(m.a) ? m.b : m.a; }

    boolean admin(Player p) {
        return p.getGameMode() == GameMode.CREATIVE && p.hasPermission("practice.admin");
    }

    String nameOf(UUID u) {
        Player p = Bukkit.getPlayer(u);
        if (p != null) return p.getName();
        String n = Bukkit.getOfflinePlayer(u).getName();
        return n == null ? "?" : n;
    }

    // ---------------- queue ----------------
    public void openQueue(Player p, boolean ranked) {
        Menu m = new Menu("queue");
        m.ranked = ranked;
        m.inv = Bukkit.createInventory(m, 27, ranked ? "§8Ranked Queue" : "§8Unranked Queue");
        int slot = 10;
        for (Kit k : Kits.ALL.values()) {
            m.kits.add(k);
            LinkedList<UUID> q = queues.get(k.name + ":" + ranked);
            List<String> lore = new ArrayList<>();
            lore.add("§7In queue: §f" + (q == null ? 0 : q.size()));
            if (ranked) lore.add("§7Your Elo: §f" + pl.stats.elo(p.getUniqueId(), k.name));
            lore.add("§aClick to join");
            m.inv.setItem(slot++, Kits.icon(k.icon, "§e" + k.name, lore));
        }
        p.openInventory(m.inv);
    }

    public void joinQueue(Player p, Kit k, boolean ranked) {
        if (inMatch(p)) return;
        leaveQueue(p);
        String key = k.name + ":" + ranked;
        queues.computeIfAbsent(key, x -> new LinkedList<>()).add(p.getUniqueId());
        queued.put(p.getUniqueId(), key);
        p.sendMessage("§aJoined the §e" + k.name + (ranked ? " §c(Ranked)" : " §7(Unranked)") + " §aqueue. §7Use /leave to cancel.");
        pl.lobbyItems(p);
        tryQueues();
    }

    public boolean leaveQueue(Player p) {
        String key = queued.remove(p.getUniqueId());
        if (key == null) return false;
        LinkedList<UUID> q = queues.get(key);
        if (q != null) q.remove(p.getUniqueId());
        return true;
    }

    public void leave(Player p) {
        Match m = matches.get(p.getUniqueId());
        if (m != null) {
            if (!m.ended) end(m, other(m, p.getUniqueId()));
            return;
        }
        if (leaveQueue(p)) {
            p.sendMessage("§cYou left the queue.");
            pl.lobbyItems(p);
        } else {
            p.sendMessage("§7You are not in a queue.");
        }
    }

    void tryQueues() {
        for (Map.Entry<String, LinkedList<UUID>> e : queues.entrySet()) {
            LinkedList<UUID> q = e.getValue();
            q.removeIf(u -> Bukkit.getPlayer(u) == null || matches.containsKey(u));
            while (q.size() >= 2) {
                Arena ar = freeArena();
                if (ar == null) return;
                UUID u1 = q.poll(), u2 = q.poll();
                queued.remove(u1);
                queued.remove(u2);
                String[] parts = e.getKey().split(":");
                start(Bukkit.getPlayer(u1), Bukkit.getPlayer(u2), Kits.find(parts[0]), Boolean.parseBoolean(parts[1]), ar);
            }
        }
    }

    // ---------------- duel requests ----------------
    public void request(Player from, Player to, Kit k) {
        if (from.equals(to)) { from.sendMessage("§cYou can't duel yourself."); return; }
        if (inMatch(from) || inMatch(to)) { from.sendMessage("§cOne of you is already in a match."); return; }
        Req r = new Req();
        r.from = from.getUniqueId();
        r.kit = k.name;
        r.time = System.currentTimeMillis();
        requests.put(to.getUniqueId(), r);
        from.sendMessage("§aDuel request (" + k.name + ") sent to §e" + to.getName());
        LegacyComponentSerializer ser = LegacyComponentSerializer.legacySection();
        Component msg = ser.deserialize("§e" + from.getName() + " §7challenged you to a §e" + k.name + " §7duel! ")
                .append(ser.deserialize("§a§l[ACCEPT]").clickEvent(ClickEvent.runCommand("/duel accept " + from.getName())));
        to.sendMessage(msg);
    }

    public void accept(Player to, Player from) {
        Req r = requests.get(to.getUniqueId());
        if (r == null || !r.from.equals(from.getUniqueId()) || System.currentTimeMillis() - r.time > 60_000) {
            to.sendMessage("§cNo valid duel request from that player.");
            return;
        }
        if (inMatch(to) || inMatch(from)) { to.sendMessage("§cOne of you is already in a match."); return; }
        Arena ar = freeArena();
        if (ar == null) { to.sendMessage("§cNo free arena right now, try again soon."); return; }
        requests.remove(to.getUniqueId());
        leaveQueue(to);
        leaveQueue(from);
        start(from, to, Kits.find(r.kit), false, ar);
    }

    // ---------------- match flow ----------------
    void start(Player a, Player b, Kit k, boolean ranked, Arena ar) {
        Match m = new Match();
        m.arena = ar;
        m.kit = k;
        m.ranked = ranked;
        m.a = a.getUniqueId();
        m.b = b.getUniqueId();
        ar.busy = true;
        matches.put(m.a, m);
        matches.put(m.b, m);
        prepare(a, ar.s1, k);
        prepare(b, ar.s2, k);
        String info = "§7Match: §e" + k.name + (ranked ? " §c(Ranked)" : " §7(Unranked)");
        a.sendMessage(info + " §7vs §f" + b.getName());
        b.sendMessage(info + " §7vs §f" + a.getName());
        int cd = Math.max(1, pl.getConfig().getInt("countdown", 5));
        new BukkitRunnable() {
            int t = cd;

            @Override
            public void run() {
                if (m.ended) { cancel(); return; }
                Player pa = Bukkit.getPlayer(m.a), pb = Bukkit.getPlayer(m.b);
                if (t <= 0) {
                    m.live = true;
                    for (Player p : new Player[]{pa, pb}) if (p != null) p.sendTitle("§a§lFIGHT!", "", 0, 20, 5);
                    cancel();
                    return;
                }
                for (Player p : new Player[]{pa, pb}) if (p != null) p.sendTitle("§e" + t, "§7" + k.name, 0, 25, 0);
                t--;
            }
        }.runTaskTimer(pl, 0L, 20L);
    }

    void prepare(Player p, Location loc, Kit k) {
        p.closeInventory();
        p.teleport(loc);
        p.setGameMode(GameMode.SURVIVAL);
        p.getActivePotionEffects().forEach(x -> p.removePotionEffect(x.getType()));
        p.setHealth(20);
        p.setFoodLevel(20);
        p.setSaturation(20f);
        p.setFireTicks(0);
        p.setFallDistance(0);
        p.setMaximumNoDamageTicks(k.combo ? 0 : 20);
        Kits.give(p, k);
    }

    void end(Match m, UUID winner) {
        if (m.ended) return;
        m.ended = true;
        m.live = false;
        UUID loser = other(m, winner);
        int d = pl.stats.record(winner, loser, m.kit.name, m.ranked);
        Player w = Bukkit.getPlayer(winner), l = Bukkit.getPlayer(loser);
        if (w != null) {
            String elo = m.ranked ? " §7(Elo §a+" + d + "§7 → " + pl.stats.elo(winner, m.kit.name) + ")" : "";
            w.sendMessage("§a§lVICTORY! §7You beat §f" + nameOf(loser) + elo);
            w.sendTitle("§a§lVICTORY", "§7vs " + nameOf(loser), 5, 40, 10);
        }
        if (l != null) {
            String elo = m.ranked ? " §7(Elo §c-" + d + "§7 → " + pl.stats.elo(loser, m.kit.name) + ")" : "";
            l.sendMessage("§c§lDEFEAT! §7You lost to §f" + nameOf(winner) + elo);
            l.sendTitle("§c§lDEFEAT", "§7vs " + nameOf(winner), 5, 40, 10);
            l.setGameMode(GameMode.SPECTATOR);
        }
        Bukkit.getScheduler().runTaskLater(pl, () -> {
            rollback(m);
            matches.remove(m.a);
            matches.remove(m.b);
            m.arena.busy = false;
            for (UUID u : new UUID[]{m.a, m.b}) {
                Player p = Bukkit.getPlayer(u);
                if (p != null) pl.toLobby(p);
            }
            tryQueues();
        }, 60L);
    }

    void rollback(Match m) {
        for (Location loc : m.placed) loc.getBlock().setType(Material.AIR);
        m.placed.clear();
    }

    public void shutdown() {
        for (Match m : new HashSet<>(matches.values())) {
            rollback(m);
            m.arena.busy = false;
        }
    }

    // ---------------- events ----------------
    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Match m = matches.get(p.getUniqueId());
        if (m == null) { e.setCancelled(true); return; }
        if (!m.live) { e.setCancelled(true); return; }
        if (m.kit.noDamage) {
            if (e instanceof EntityDamageByEntityEvent) e.setDamage(0); else e.setCancelled(true);
            return;
        }
        if (p.getHealth() - e.getFinalDamage() <= 0) {
            e.setCancelled(true);
            end(m, other(m, p.getUniqueId()));
        }
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        Match m = matches.get(p.getUniqueId());
        if (m == null || m.ended) return;
        Location f = e.getFrom(), t = e.getTo();
        if (t == null) return;
        if (!m.live) {
            if (f.getX() != t.getX() || f.getZ() != t.getZ()) {
                Location n = f.clone();
                n.setYaw(t.getYaw());
                n.setPitch(t.getPitch());
                e.setTo(n);
            }
            return;
        }
        double base = Math.min(m.arena.s1.getY(), m.arena.s2.getY());
        if (t.getY() < base - (m.kit.noDamage ? 2 : 40)) end(m, other(m, p.getUniqueId()));
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        Match m = matches.get(p.getUniqueId());
        if (m == null) { if (!admin(p)) e.setCancelled(true); return; }
        if (!m.live || !m.kit.build) { e.setCancelled(true); return; }
        m.placed.add(e.getBlock().getLocation());
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Match m = matches.get(p.getUniqueId());
        if (m == null) { if (!admin(p)) e.setCancelled(true); return; }
        if (!m.placed.contains(e.getBlock().getLocation())) { e.setCancelled(true); return; }
        e.setDropItems(false);
    }

    @EventHandler
    public void onFood(FoodLevelChangeEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Match m = matches.get(p.getUniqueId());
        if (m == null || m.kit.noDamage) e.setCancelled(true);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        Player p = e.getPlayer();
        if (!inMatch(p) && !admin(p)) e.setCancelled(true);
    }

    @EventHandler
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && !inMatch(p) && !admin(p)) e.setCancelled(true);
    }

    @EventHandler
    public void onLobbyInv(InventoryClickEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) return;
        Player p = (Player) e.getWhoClicked();
        if (inMatch(p) || admin(p)) return;
        e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        leaveQueue(p);
        requests.remove(p.getUniqueId());
        Match m = matches.get(p.getUniqueId());
        if (m != null && !m.ended) end(m, other(m, p.getUniqueId()));
    }
}

class Cmds implements CommandExecutor {
    final PracticePlugin pl;

    public Cmds(PracticePlugin pl) {
        this.pl = pl;
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!(s instanceof Player p)) {
            s.sendMessage("Players only.");
            return true;
        }
        switch (c.getName().toLowerCase()) {
            case "duel" -> duel(p, a);
            case "queue" -> {
                if (pl.duels.inMatch(p)) p.sendMessage("§cYou are in a match.");
                else pl.duels.openQueue(p, a.length > 0 && a[0].equalsIgnoreCase("ranked"));
            }
            case "leave" -> pl.duels.leave(p);
            case "kiteditor" -> {
                if (pl.duels.inMatch(p)) p.sendMessage("§cYou are in a match.");
                else pl.editor.openPick(p);
            }
            case "stats" -> stats(p, a);
            case "leaderboard" -> leaderboard(p, a);
            case "arena" -> arena(p, a);
            case "setlobby" -> {
                if (!p.hasPermission("practice.admin")) { p.sendMessage("§cNo permission."); return true; }
                pl.setLobby(p.getLocation());
                p.sendMessage("§aLobby spawn set.");
            }
            case "lobby" -> {
                if (pl.duels.inMatch(p)) { p.sendMessage("§cUse /leave to forfeit your match first."); return true; }
                pl.duels.leaveQueue(p);
                pl.toLobby(p);
            }
            default -> { }
        }
        return true;
    }

    void duel(Player p, String[] a) {
        if (a.length == 2 && a[0].equalsIgnoreCase("accept")) {
            Player from = Bukkit.getPlayerExact(a[1]);
            if (from == null) { p.sendMessage("§cPlayer not found."); return; }
            pl.duels.accept(p, from);
            return;
        }
        if (a.length < 2) {
            p.sendMessage("§eUsage: /duel <player> <kit>  §7Kits: " + String.join(", ", Kits.ALL.keySet()));
            return;
        }
        Player to = Bukkit.getPlayerExact(a[0]);
        Kit k = Kits.find(a[1]);
        if (to == null) { p.sendMessage("§cPlayer not found."); return; }
        if (k == null) { p.sendMessage("§cUnknown kit. Kits: " + String.join(", ", Kits.ALL.keySet())); return; }
        pl.duels.request(p, to, k);
    }

    void stats(Player p, String[] a) {
        OfflinePlayer t = a.length > 0 ? Bukkit.getOfflinePlayer(a[0]) : p;
        UUID id = t.getUniqueId();
        p.sendMessage("§6§lStats: §f" + (t.getName() == null ? a[0] : t.getName()));
        for (Kit k : Kits.ALL.values()) {
            p.sendMessage("§e" + k.name + " §7Elo §f" + pl.stats.elo(id, k.name)
                    + " §7W §a" + pl.stats.wins(id, k.name) + " §7L §c" + pl.stats.losses(id, k.name));
        }
    }

    void leaderboard(Player p, String[] a) {
        Kit k = a.length > 0 ? Kits.find(a[0]) : null;
        if (k == null) {
            p.sendMessage("§eUsage: /leaderboard <kit>  §7Kits: " + String.join(", ", Kits.ALL.keySet()));
            return;
        }
        p.sendMessage("§6§lTop 10 - " + k.name);
        int i = 1;
        for (Map.Entry<String, Integer> e : pl.stats.top(k.name, 10)) {
            p.sendMessage("§e#" + (i++) + " §f" + e.getKey() + " §7- §a" + e.getValue());
        }
    }

    void arena(Player p, String[] a) {
        if (!p.hasPermission("practice.admin")) { p.sendMessage("§cNo permission."); return; }
        if (a.length == 0) {
            p.sendMessage("§e/arena create <name> | set <name> <1|2> | delete <name> | list");
            return;
        }
        switch (a[0].toLowerCase()) {
            case "create" -> {
                if (a.length < 2) { p.sendMessage("§c/arena create <name>"); return; }
                p.sendMessage(pl.duels.createArena(a[1]) ? "§aArena created. Now stand at each spawn and use /arena set " + a[1] + " 1 and 2."
                        : "§cThat arena already exists.");
            }
            case "set" -> {
                if (a.length < 3 || !(a[2].equals("1") || a[2].equals("2"))) { p.sendMessage("§c/arena set <name> <1|2>"); return; }
                p.sendMessage(pl.duels.setSpawn(a[1], Integer.parseInt(a[2]), p.getLocation())
                        ? "§aSpawn " + a[2] + " saved." : "§cArena not found.");
            }
            case "delete" -> {
                if (a.length < 2) { p.sendMessage("§c/arena delete <name>"); return; }
                p.sendMessage(pl.duels.deleteArena(a[1]) ? "§aArena deleted." : "§cArena not found or in use.");
            }
            case "list" -> {
                for (Duels.Arena ar : pl.duels.allArenas()) {
                    p.sendMessage("§e" + ar.name + " §7- " + (ar.busy ? "§cin use" : "§afree")
                            + ((ar.s1 == null || ar.s2 == null) ? " §7(spawns not set)" : ""));
                }
            }
            default -> p.sendMessage("§e/arena create <name> | set <name> <1|2> | delete <name> | list");
        }
    }
}
