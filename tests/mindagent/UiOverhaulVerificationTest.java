package mindagent;

import arc.input.KeyCode;
import arc.struct.Seq;
import mindagent.agent.AgentInfo;
import mindagent.agent.CommandInfo;
import mindagent.agent.ModelInfo;
import mindagent.config.AgentConfig;
import mindagent.ui.AgentKeybinds;
import mindagent.ui.CommandAutocomplete;

import java.util.List;

public class UiOverhaulVerificationTest{
    public static void main(String[] args){
        testConfigKeybindAndEdgeHandle();
        testPanelPositionPersistenceAndReset();
        testKeybindResolution();
        testCommandAutocompleteStage1();
        testCommandAutocompleteStage2();
        testCommandAutocompleteIgnoresNonCommands();
        System.out.println("ALL UI OVERHAUL CHECKS PASSED");
    }

    private static void testConfigKeybindAndEdgeHandle(){
        AgentConfig cfg = new AgentConfig();
        assertEq("f9", cfg.toggleKeyName(), "default toggle key is f9");
        cfg.setToggleKeyName("f10");
        assertEq("f10", cfg.toggleKeyName(), "toggle key round-trip");
        cfg.setToggleKeyName("   ");
        assertEq("f9", cfg.toggleKeyName(), "blank toggle key falls back to f9");

        assertTrue(cfg.showEdgeHandle(), "showEdgeHandle defaults to true");
        cfg.setShowEdgeHandle(false);
        assertTrue(!cfg.showEdgeHandle(), "showEdgeHandle round-trip false");
    }

    private static void testPanelPositionPersistenceAndReset(){
        AgentConfig cfg = new AgentConfig();
        assertEq(-1f, cfg.compactPosX(), "compactPosX defaults to -1");
        assertEq(-1f, cfg.compactPosY(), "compactPosY defaults to -1");
        assertEq(-1f, cfg.expandedPosX(), "expandedPosX defaults to -1");
        assertEq(-1f, cfg.expandedPosY(), "expandedPosY defaults to -1");

        cfg.setCompactPos(820f, 140f);
        cfg.setExpandedPos(120f, 90f);
        assertEq(820f, cfg.compactPosX(), "compactPosX saved");
        assertEq(140f, cfg.compactPosY(), "compactPosY saved");
        assertEq(120f, cfg.expandedPosX(), "expandedPosX saved");
        assertEq(90f, cfg.expandedPosY(), "expandedPosY saved");

        cfg.resetPanelPositions();
        assertEq(-1f, cfg.compactPosX(), "compactPosX reset");
        assertEq(-1f, cfg.compactPosY(), "compactPosY reset");
        assertEq(-1f, cfg.expandedPosX(), "expandedPosX reset");
        assertEq(-1f, cfg.expandedPosY(), "expandedPosY reset");
    }

    private static void testKeybindResolution(){
        AgentConfig cfg = new AgentConfig();
        assertEq(KeyCode.f9, AgentKeybinds.resolveToggleKey(cfg), "default resolves to F9");
        cfg.setToggleKeyName("F10");
        assertEq(KeyCode.f10, AgentKeybinds.resolveToggleKey(cfg), "case-insensitive F10");
        cfg.setToggleKeyName("not_a_real_key");
        assertEq(KeyCode.f9, AgentKeybinds.resolveToggleKey(cfg), "invalid key falls back to F9");
    }

    private static void testCommandAutocompleteStage1(){
        Seq<CommandInfo> ocCmds = Seq.with(
            new CommandInfo("goal", "Run autonomous goal loop"),
            new CommandInfo("review", "Review workspace diff"),
            new CommandInfo("model", "Duplicate name should not override builtin")
        );

        List<CommandAutocomplete.Suggestion> all = CommandAutocomplete.suggest("/", ocCmds, new Seq<>(), new Seq<>(), 30);
        assertTrue(all.size() >= CommandAutocomplete.BUILTIN_COMMANDS.size() + 2, "merged builtin + custom commands");
        assertTrue(all.stream().anyMatch(s -> s.insertText().equals("/goal ")), "custom /goal included with trailing space");
        assertEq(1L, all.stream().filter(s -> s.insertText().startsWith("/model ")).count(), "duplicate /model deduped");

        List<CommandAutocomplete.Suggestion> mo = CommandAutocomplete.suggest("/mo", ocCmds, new Seq<>(), new Seq<>(), 6);
        assertTrue(mo.size() >= 2, "/mo matches model and models");
        assertEq("/model ", mo.get(0).insertText(), "/model ranked first");
        assertTrue(mo.get(0).needsMoreArgs() && !mo.get(0).autoSubmit(), "/model opens stage 2");
        assertEq("/models", mo.get(1).insertText(), "/models ranked second");
        assertTrue(mo.get(1).autoSubmit(), "/models auto-submits");

        List<CommandAutocomplete.Suggestion> go = CommandAutocomplete.suggest("/go", ocCmds, new Seq<>(), new Seq<>(), 6);
        assertEq(1, go.size(), "/go matches custom /goal");
        assertEq("/goal ", go.get(0).insertText(), "/goal insertText");
        assertEq("Run autonomous goal loop", go.get(0).description(), "/goal description preserved");
    }

    private static void testCommandAutocompleteStage2(){
        Seq<ModelInfo> models = Seq.with(
            new ModelInfo("google", "gemini-3-flash-preview", "Gemini 3 Flash", "active", true, 1000000, 65536),
            new ModelInfo("openai", "gpt-5", "GPT-5", "active", true, 200000, 32000),
            new ModelInfo("google", "gemini-disabled", "Gemini Disabled", "inactive", false, 100000, 8000)
        );
        Seq<AgentInfo> agents = Seq.with(
            new AgentInfo("build", "Build", "Default builder", "primary", false),
            new AgentInfo("plan", "Plan", "Read-only planner", "primary", false),
            new AgentInfo("secret", "Secret", "Hidden agent", "subagent", true)
        );

        List<CommandAutocomplete.Suggestion> mSug = CommandAutocomplete.suggest("/model gem", new Seq<>(), models, agents, 6);
        assertEq(1, mSug.size(), "only enabled matching model returned");
        assertEq("/model google/gemini-3-flash-preview", mSug.get(0).insertText(), "model insertText");
        assertTrue(mSug.get(0).autoSubmit(), "model suggestion auto-submits");

        List<CommandAutocomplete.Suggestion> aSug = CommandAutocomplete.suggest("/agent b", new Seq<>(), models, agents, 6);
        assertEq(1, aSug.size(), "matching non-hidden agent returned");
        assertEq("/agent build", aSug.get(0).insertText(), "agent insertText");

        List<CommandAutocomplete.Suggestion> allAgents = CommandAutocomplete.suggest("/agent ", new Seq<>(), models, agents, 6);
        assertEq(2, allAgents.size(), "hidden agent excluded");

        List<CommandAutocomplete.Suggestion> goalArgs = CommandAutocomplete.suggest("/goal beat wave 10", new Seq<>(), models, agents, 6);
        assertTrue(goalArgs.isEmpty(), "free-form /goal args return empty list so Enter submits");
    }

    private static void testCommandAutocompleteIgnoresNonCommands(){
        assertTrue(CommandAutocomplete.suggest("hello", new Seq<>(), new Seq<>(), new Seq<>(), 6).isEmpty(), "plain text ignored");
        assertTrue(CommandAutocomplete.suggest("/model\nfoo", new Seq<>(), new Seq<>(), new Seq<>(), 6).isEmpty(), "multiline ignored");
        assertTrue(CommandAutocomplete.suggest("", new Seq<>(), new Seq<>(), new Seq<>(), 6).isEmpty(), "empty ignored");
        assertTrue(CommandAutocomplete.suggest(null, new Seq<>(), new Seq<>(), new Seq<>(), 6).isEmpty(), "null ignored");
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
