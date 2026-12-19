package com.sorakoi.sbtranslate.environment;
import net.minecraft.client.Minecraft;
import net.minecraft.world.scores.*;
import com.sorakoi.sbtranslate.translation.TranslationManager;
import java.util.*;

public final class SkyBlockContext {
    private Object level;
    private int stableTicks;
    private boolean confirmed;
    private static final java.util.regex.Pattern PORT=java.util.regex.Pattern.compile(":\\d+$");
    private static boolean eligible(String host,String brand,String title) {
        if(!title.startsWith("SKYBLOCK"))return false;
        host = PORT.matcher(host.toLowerCase(Locale.ROOT)).replaceFirst("");
        boolean hypixel = (host.equals("hypixel.net") || host.endsWith(".hypixel.net")) && brand != null && brand.toLowerCase(Locale.ROOT).contains("hypixel");
        return hypixel;
    }
    private static final class Evidence {
        boolean website,field;
        boolean accept(String line) {
            website |= line.contains("www.hypixel.net");
            field |= line.startsWith("Purse:") || line.startsWith("Piggy:") || line.contains("⏣");
            return website && field;
        }
    }
    public static boolean evidence(String host, String brand, String title, List<String> lines) {
        return eligible(host,brand,title) && lines.stream().anyMatch(new Evidence()::accept);
    }
    public void tick(Minecraft client) {
        if (client.level != level) { reset(); level = client.level; }
        var connection = client.getConnection();
        if (client.level == null || client.player == null || connection == null || client.hasSingleplayerServer() || connection.getServerData() == null) { reset(); return; }
        // Match Hud.extractScoreboardSidebar: a team-color sidebar takes precedence.
        Scoreboard board = client.level.getScoreboard();
        Objective objective = null;
        PlayerTeam team = board.getPlayersTeam(client.player.getScoreboardName());
        DisplaySlot slot = team == null ? null : team.getColor().map(TeamColor::displaySlot).orElse(null);
        if (slot != null) objective = board.getDisplayObjective(slot);
        if (objective == null) objective = board.getDisplayObjective(DisplaySlot.SIDEBAR);
        boolean valid=false;
        if (objective != null && eligible(connection.getServerData().ip,connection.serverBrand(),
                TranslationManager.plain(objective.getDisplayName().getString()))) {
            var evidence=new Evidence();
            for (var entry : board.listPlayerScores(objective)) {
                var row=PlayerTeam.formatNameForTeam(board.getPlayersTeam(entry.owner()),entry.ownerName());
                if(evidence.accept(TranslationManager.plain(row.getString()).trim())){valid=true;break;}
            }
        }
        stableTicks = valid ? Math.min(stableTicks + 1, 20) : 0; confirmed = stableTicks >= 10;
    }
    public boolean confirmed() { return confirmed; }
    public void reset() { level = null; stableTicks = 0; confirmed = false; }
}
