package ru.one.revival;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.entity.Player;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;

public class RevivalCommand implements CommandExecutor {

    private RevivalPlugin plugin;

    public RevivalCommand(RevivalPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("revival.admin")) {
            sender.sendMessage("§cНет прав на использование этой команды!");
            return true;
        }

        if (args.length > 0 && args[0].equals("reload")) {
            plugin.loadConfig();
            sender.sendMessage("§aКонфиг перезагружен!");
            return true;
        }

        if (args.length > 0 && args[0].equals("revive")) {
            // Allow command block usage via @p
            if (args.length > 1) {
                Player target = getServer().getPlayer(args[1]);
                if (target != null && plugin.getDeadPlayers().containsKey(target.getUniqueId())) {
                    plugin.revivePlayer(target.getUniqueId());
                    sender.sendMessage("§aИгрок " + target.getName() + " воскрешен!");
                } else {
                    sender.sendMessage("§cИгрок не найден или уже жив!");
                }
                return true;
            }
            
            // Legacy behavior for players
            if (!(sender instanceof Player)) {
                sender.sendMessage("§cЭта команда только для игроков! Используйте /revival revive <имя> для командных блоков.");
                return true;
            }
            Player player = (Player) sender;
            // Find nearest dead player body
            Location playerLoc = player.getLocation();
            DeadPlayerData nearest = null;
            double minDist = Double.MAX_VALUE;
            for (DeadPlayerData data : plugin.getDeadPlayers().values()) {
                double dist = data.deathLocation.distance(playerLoc);
                if (dist < minDist) {
                    minDist = dist;
                    nearest = data;
                }
            }
            if (nearest != null && minDist < 10) { // Within 10 blocks
                plugin.revivePlayer(nearest.uuid);
                sender.sendMessage("§aБлижайший игрок воскрешен!");
            } else {
                sender.sendMessage("§cНет мертвых игроков поблизости!");
            }
            return true;
        }

        sender.sendMessage("§eИспользование: /revival reload | /revival revive [@p|имя]");
        return true;
    }
}