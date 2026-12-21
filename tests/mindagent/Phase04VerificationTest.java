package mindagent;

import mindagent.ui.AgentChatTab;
import mindagent.ui.CoordLinkParser;
import mindustry.Vars;

import java.util.List;

public class Phase04VerificationTest{
    public static void main(String[] args){
        // 1. CoordLinkParser tests
        List<CoordLinkParser.TileCoord> coords = CoordLinkParser.parse(
            "Check router at (48, 59), duplicate (48,59), generator (12, 7), ignore (-5, 3) and foo(1,2) and (99999, 1)."
        );
        assertEq(2, coords.size(), "2 valid deduplicated coords");
        assertEq(new CoordLinkParser.TileCoord(48, 59), coords.get(0), "first coord");
        assertEq(new CoordLinkParser.TileCoord(12, 7), coords.get(1), "second coord");

        // Cap at 12 coords
        StringBuilder many = new StringBuilder();
        for(int i = 0; i < 25; i++){
            many.append("(").append(i).append(", ").append(i + 1).append(") ");
        }
        assertEq(CoordLinkParser.MAX_COORDS_PER_MESSAGE, CoordLinkParser.parse(many.toString()).size(), "capped at 12 coords");

        // Markup escape
        assertEq("[[scarlet]hi[[/]", CoordLinkParser.escapeMarkup("[scarlet]hi[/]"), "escapeMarkup doubles '['");
        assertEq("", CoordLinkParser.escapeMarkup(null), "escapeMarkup handles null");

        // 2. Local slash command parser tests
        assertTrue(AgentChatTab.parseSlashCommand("hello world") == null, "plain text is not slash command");
        assertTrue(AgentChatTab.parseSlashCommand("/") == null, "bare slash ignored");
        AgentChatTab.SlashCommand cd = AgentChatTab.parseSlashCommand("  /CD D:\\work\\my app  ");
        assertTrue(cd != null, "cd parsed");
        assertEq("cd", cd.name(), "cd name lowercased");
        assertEq("D:\\work\\my app", cd.arg(), "cd arg preserved");
        AgentChatTab.SlashCommand compact = AgentChatTab.parseSlashCommand("/compact");
        assertTrue(compact != null && "compact".equals(compact.name()) && "".equals(compact.arg()), "compact parsed");

        // 3. Headless safety: MindAgentMod constructs cleanly with Vars.headless = true and null Core.scene
        boolean prevHeadless = Vars.headless;
        try{
            Vars.headless = true;
            MindAgentMod mod = new MindAgentMod();
            assertTrue(mod.config() != null && mod.mcpServer() != null && mod.backend() != null, "headless mod constructed");
        }finally{
            Vars.headless = prevHeadless;
        }

        System.out.println("ALL PHASE 4 CHECKS PASSED");
    }

    private static void assertTrue(boolean cond, String msg){
        if(!cond) throw new AssertionError("FAIL: " + msg);
    }

    private static void assertEq(Object expected, Object actual, String msg){
        if(expected == null ? actual != null : !expected.equals(actual)){
            throw new AssertionError("FAIL: " + msg + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }
}
