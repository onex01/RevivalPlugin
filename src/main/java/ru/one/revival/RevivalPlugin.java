package ru.one.revival;

import org.bukkit.*;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.entity.Player;
import org.bukkit.command.CommandSender;

import java.util.*;

public class RevivalPlugin extends JavaPlugin implements Listener {

    private Scoreboard scoreboard;
    private Map<UUID, DeadPlayerData> deadPlayers = new HashMap<>();
    private Map<Location, UUID> bodyLocations = new HashMap<>();
    private Map<UUID, Inventory> teamSelectionGUIs = new HashMap<>();
    private List<String> excludedTeams;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        scoreboard = getServer().getScoreboardManager().getMainScoreboard();
        loadConfig();
        getCommand("revival").setExecutor(new RevivalCommand(this));
        getLogger().info("RevivalPlugin enabled!");
    }

    public void loadConfig() {
        saveDefaultConfig();
        excludedTeams = getConfig().getStringList("excludedTeams");
    }

    public Map<UUID, DeadPlayerData> getDeadPlayers() {
        return deadPlayers;
    }

    @Override
    public void onDisable() {
        // Cleanup
        for (DeadPlayerData data : deadPlayers.values()) {
            if (data.timer != null) {
                data.timer.cancel();
            }
            if (data.followTask != null) {
                data.followTask.cancel();
            }
        }
        getLogger().info("RevivalPlugin disabled!");
    }

    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        Location deathLoc = player.getLocation();

        // Check if player is in a team
        Team team = scoreboard.getEntryTeam(player.getName());
        if (team == null || excludedTeams.contains(team.getName())) {
            // Not in team or excluded, normal death
            return;
        }

        // Cancel normal death drops
        event.setKeepInventory(true);
        event.setKeepLevel(true);
        event.getDrops().clear();

        // Set to spectator
        player.setGameMode(GameMode.SPECTATOR);

        // Announce death coordinates to team
        String color = team.getColor().toString();
        getServer().broadcastMessage(color + player.getName() + " §fумер! Координаты: " + deathLoc.getBlockX() + ", " + deathLoc.getBlockY() + ", " + deathLoc.getBlockZ());

        // Create dead player data
        DeadPlayerData data = new DeadPlayerData(player.getUniqueId(), deathLoc, team, player.getInventory().getContents().clone(), player.getLevel());
        deadPlayers.put(player.getUniqueId(), data);
        bodyLocations.put(deathLoc, player.getUniqueId());

        // Create visual body
        ArmorStand body = (ArmorStand) deathLoc.getWorld().spawnEntity(deathLoc, EntityType.ARMOR_STAND);
        body.setCustomName(team.getColor() + player.getName() + " (мертв)");
        body.setCustomNameVisible(true);
        body.setGravity(false);
        body.setInvulnerable(true);
        // Set equipment
        body.getEquipment().setHelmet(player.getInventory().getHelmet());
        body.getEquipment().setChestplate(player.getInventory().getChestplate());
        body.getEquipment().setLeggings(player.getInventory().getLeggings());
        body.getEquipment().setBoots(player.getInventory().getBoots());
        data.bodyEntity = body;

        // Start spectator follow task
        data.followTask = new org.bukkit.scheduler.BukkitRunnable() {
            @Override
            public void run() {
                Player deadPlayer = getServer().getPlayer(data.uuid);
                if (deadPlayer != null && deadPlayer.getGameMode() == GameMode.SPECTATOR) {
                    List<Player> teamPlayers = new ArrayList<>();
                    for (String entry : data.team.getEntries()) {
                        Player p = getServer().getPlayer(entry);
                        if (p != null && p.getGameMode() != GameMode.SPECTATOR) {
                            teamPlayers.add(p);
                        }
                    }
                    if (!teamPlayers.isEmpty()) {
                        Player target = teamPlayers.get(new Random().nextInt(teamPlayers.size()));
                        Location targetLoc = target.getLocation().add(0, 2, 0);
                        // Check if too far
                        if (deadPlayer.getLocation().distance(targetLoc) > 30) {
                            deadPlayer.teleport(targetLoc);
                        } else {
                            // Teleport anyway for strict following
                            deadPlayer.teleport(targetLoc);
                        }
                    }
                } else {
                    this.cancel();
                }
            }
        };
        data.followTask.runTaskTimer(this, 0, 20); // Every 1 second

        // Start timer for 10-15 minutes (random)
        int time = 10 + new Random().nextInt(6); // 10-15 min
        data.timer = new org.bukkit.scheduler.BukkitRunnable() {
            @Override
            public void run() {
                revivePlayerAtZero(player);
            }
        };
        data.timer.runTaskLater(this, time * 60 * 20); // minutes to ticks

        // TODO: Create visual body (armor stand or dropped items)
        // For simplicity, we'll use location-based interaction
    }

    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        Location loc = event.getClickedBlock() != null ? event.getClickedBlock().getLocation() : player.getLocation();

        // Check if interacting near a body
        for (Map.Entry<Location, UUID> entry : bodyLocations.entrySet()) {
            if (entry.getKey().distance(loc) < 2) {
                UUID deadUUID = entry.getValue();
                DeadPlayerData data = deadPlayers.get(deadUUID);
                if (data != null) {
                    Team playerTeam = scoreboard.getEntryTeam(player.getName());
                    if (playerTeam != null && playerTeam.equals(data.team)) {
                        // Same team, offer revival
                        openRevivalGUI(player, deadUUID);
                    } else {
                        // Enemy team, offer looting
                        openLootGUI(player, deadUUID);
                    }
                    event.setCancelled(true);
                    return;
                }
            }
        }
    }

    private void openRevivalGUI(Player player, UUID deadUUID) {
        Inventory gui = getServer().createInventory(null, 9, "Воскрешение");
        ItemStack reviveItem = new ItemStack(Material.POPPY, 3);
        ItemMeta meta = reviveItem.getItemMeta();
        meta.setDisplayName("Воскресить (3 мака)");
        reviveItem.setItemMeta(meta);
        gui.setItem(4, reviveItem);
        player.openInventory(gui);
        // Store context
        teamSelectionGUIs.put(player.getUniqueId(), gui); // Misuse, but for demo
    }

    private void openLootGUI(Player player, UUID deadUUID) {
        DeadPlayerData data = deadPlayers.get(deadUUID);
        if (data == null) return;
        Inventory gui = getServer().createInventory(null, 54, "Добыча");
        gui.setContents(data.inventory);
        player.openInventory(gui);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;
        Player player = (Player) event.getWhoClicked();
        String title = event.getView().getTitle();

        if (title.equals("Воскрешение")) {
            event.setCancelled(true);
            if (event.getCurrentItem() != null && event.getCurrentItem().getType() == Material.POPPY) {
                if (player.getInventory().containsAtLeast(new ItemStack(Material.POPPY), 3)) {
                    // Remove poppies
                    player.getInventory().removeItem(new ItemStack(Material.POPPY, 3));
                    // Find dead player
                    for (Map.Entry<Location, UUID> entry : bodyLocations.entrySet()) {
                        if (entry.getKey().distance(player.getLocation()) < 2) {
                            UUID deadUUID = entry.getValue();
                            revivePlayer(deadUUID);
                            break;
                        }
                    }
                } else {
                    player.sendMessage("Недостаточно маков!");
                }
            }
        } else if (title.equals("Добыча")) {
            // Allow taking items
            return; // Don't cancel
        } else if (title.equals("Выбор команды")) {
            event.setCancelled(true);
            ItemStack item = event.getCurrentItem();
            if (item != null) {
                if (item.getType() == Material.BARRIER) {
                    // Solo
                    player.sendMessage("Вы выбрали одиночную игру!");
                    player.closeInventory();
                } else if (item.getType().name().endsWith("_WOOL")) {
                    // Join team
                    String teamName = item.getItemMeta().getDisplayName().substring(2); // Remove color code
                    Team team = scoreboard.getTeam(teamName);
                    if (team != null) {
                        team.addEntry(player.getName());
                        player.sendMessage("Вы присоединились к команде " + team.getColor() + teamName);
                        // Random teleport if near spawn
                        Location zero = new Location(player.getWorld(), 0, 0, 0);
                        if (player.getLocation().distance(zero) < 100) {
                            Random random = new Random();
                            int x = 0 + random.nextInt(3001) - 1500;
                            int z = 0 + random.nextInt(3001) - 1500;
                            int y = player.getWorld().getHighestBlockYAt(x, z) + 1;
                            Location newLoc = new Location(player.getWorld(), x, y, z);
                            player.teleport(newLoc);
                            player.sendMessage("§aВы были случайно телепортированы после выбора команды!");
                        }
                        player.closeInventory();
                    }
                }
            }
        }
    }

    private void revivePlayer(UUID uuid) {
        DeadPlayerData data = deadPlayers.remove(uuid);
        if (data == null) return;
        bodyLocations.values().removeIf(v -> v.equals(uuid));

        // Remove body
        if (data.bodyEntity != null) {
            data.bodyEntity.remove();
        }

        Player player = getServer().getPlayer(uuid);
        if (player != null) {
            player.setGameMode(GameMode.SURVIVAL);
            player.teleport(data.deathLocation);
            player.getInventory().setContents(data.inventory);
            player.setLevel(data.level);
            player.sendMessage("Вы воскрешены!");
        }
        if (data.timer != null) {
            data.timer.cancel();
        }
        if (data.followTask != null) {
            data.followTask.cancel();
        }
    }

    private void revivePlayerAtZero(Player player) {
        DeadPlayerData data = deadPlayers.remove(player.getUniqueId());
        if (data != null) {
            bodyLocations.values().removeIf(v -> v.equals(player.getUniqueId()));
            if (data.bodyEntity != null) {
                data.bodyEntity.remove();
            }
            if (data.timer != null) {
                data.timer.cancel();
            }
            if (data.followTask != null) {
                data.followTask.cancel();
            }
        }

        player.setGameMode(GameMode.SURVIVAL);
        player.teleport(new Location(player.getWorld(), 0, 100, 0)); // Safe spawn
        player.getInventory().clear();
        player.setLevel(0);
        player.setExp(0);
        openTeamSelectionGUI(player);
    }

    private void openTeamSelectionGUI(Player player) {
        Inventory gui = getServer().createInventory(null, 27, "Выбор команды");
        // Add team options based on scoreboard teams
        int slot = 0;
        for (Team team : scoreboard.getTeams()) {
            Material wool = getWoolMaterial(team.getColor());
            ItemStack item = new ItemStack(wool, 1);
            ItemMeta meta = item.getItemMeta();
            meta.setDisplayName(team.getColor() + team.getName());
            List<String> lore = new ArrayList<>();
            lore.add("Игроков: " + team.getSize());
            for (String entry : team.getEntries()) {
                lore.add("- " + entry);
            }
            meta.setLore(lore);
            item.setItemMeta(meta);
            gui.setItem(slot++, item);
        }
        // Add solo option
        ItemStack solo = new ItemStack(Material.BARRIER);
        ItemMeta soloMeta = solo.getItemMeta();
        soloMeta.setDisplayName("Одиночка");
        solo.setItemMeta(soloMeta);
        gui.setItem(26, solo);

        player.openInventory(gui);
        teamSelectionGUIs.put(player.getUniqueId(), gui);
    }

    private Material getWoolMaterial(ChatColor color) {
        switch (color) {
            case RED: return Material.RED_WOOL;
            case BLUE: return Material.BLUE_WOOL;
            case GREEN: return Material.GREEN_WOOL;
            case YELLOW: return Material.YELLOW_WOOL;
            case AQUA: return Material.LIGHT_BLUE_WOOL;
            case WHITE: return Material.WHITE_WOOL;
            default: return Material.WHITE_WOOL;
        }
    }

    private static class DeadPlayerData {
        UUID uuid;
        Location deathLocation;
        Team team;
        ItemStack[] inventory;
        int level;
        org.bukkit.scheduler.BukkitRunnable timer;
        org.bukkit.scheduler.BukkitRunnable followTask;
        ArmorStand bodyEntity;

        public DeadPlayerData(UUID uuid, Location deathLocation, Team team, ItemStack[] inventory, int level) {
            this.uuid = uuid;
            this.deathLocation = deathLocation;
            this.team = team;
            this.inventory = inventory;
            this.level = level;
        }
    }
}