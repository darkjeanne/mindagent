package mindagent.ui;

import arc.struct.Seq;
import mindagent.agent.AgentInfo;
import mindagent.agent.CommandInfo;
import mindagent.agent.ModelInfo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java two-stage slash command &amp; argument autocomplete engine (no Scene2D dependency).
 */
public final class CommandAutocomplete{
    public record Suggestion(
        String insertText,
        String displayTitle,
        String description,
        boolean autoSubmit,
        boolean needsMoreArgs
    ){}

    public record CommandSpec(String name, String usage, String description, boolean takesArg){}

    public static final List<CommandSpec> BUILTIN_COMMANDS = List.of(
        new CommandSpec("new", "", "Start a fresh session", false),
        new CommandSpec("sessions", "", "Open session picker", false),
        new CommandSpec("model", "<provider/id>", "Switch active model", true),
        new CommandSpec("models", "[filter]", "Open model picker", false),
        new CommandSpec("agent", "<id>", "Switch active agent", true),
        new CommandSpec("agents", "", "List available agents", false),
        new CommandSpec("compact", "", "Compact session context", false),
        new CommandSpec("fork", "", "Fork current session", false),
        new CommandSpec("rename", "<title>", "Rename active session", true),
        new CommandSpec("diff", "", "Show session file diffs", false),
        new CommandSpec("undo", "", "Revert to last user message", false),
        new CommandSpec("commands", "", "List OpenCode custom commands", false),
        new CommandSpec("skills", "", "List OpenCode skills", false),
        new CommandSpec("cd", "<dir>", "Switch workspace directory", true),
        new CommandSpec("context", "", "Print live Mindustry context", false),
        new CommandSpec("tools", "", "Show enabled tool packs & profile", false),
        new CommandSpec("clear", "", "Clear chat transcript view", false),
        new CommandSpec("abort", "", "Interrupt current response", false),
        new CommandSpec("help", "", "Show command help", false)
    );

    private record Ranked(int rank, int order, Suggestion suggestion){}

    private CommandAutocomplete(){}

    public static List<Suggestion> suggest(
        String input,
        Seq<CommandInfo> openCodeCommands,
        Seq<ModelInfo> models,
        Seq<AgentInfo> agents,
        int maxResults
    ){
        if(input == null || maxResults <= 0) return List.of();
        if(!input.startsWith("/") || input.indexOf('\n') >= 0 || input.indexOf('\r') >= 0){
            return List.of();
        }

        String body = input.substring(1);
        int space = body.indexOf(' ');
        if(space < 0){
            return suggestCommands(body, openCodeCommands, maxResults);
        }

        String cmdName = body.substring(0, space).toLowerCase(Locale.ROOT);
        String argQuery = body.substring(space + 1).trim().toLowerCase(Locale.ROOT);
        if("model".equals(cmdName) || "models".equals(cmdName)){
            return suggestModels(argQuery, models, maxResults);
        }
        if("agent".equals(cmdName)){
            return suggestAgents(argQuery, agents, maxResults);
        }
        return List.of();
    }

    private static List<Suggestion> suggestCommands(String rawQuery, Seq<CommandInfo> openCodeCommands, int maxResults){
        String q = rawQuery.toLowerCase(Locale.ROOT);
        Map<String, CommandSpec> merged = new LinkedHashMap<>();
        for(CommandSpec spec : BUILTIN_COMMANDS){
            merged.put(spec.name().toLowerCase(Locale.ROOT), spec);
        }
        if(openCodeCommands != null){
            for(CommandInfo oc : openCodeCommands){
                if(oc == null || oc.name() == null || oc.name().isBlank()) continue;
                String name = oc.name().trim();
                String key = name.toLowerCase(Locale.ROOT);
                if(merged.containsKey(key)) continue;
                String desc = (oc.description() == null || oc.description().isBlank())
                    ? "OpenCode command" : oc.description().trim();
                merged.put(key, new CommandSpec(name, "[args]", desc, true));
            }
        }

        List<Ranked> ranked = new ArrayList<>();
        int idx = 0;
        for(CommandSpec spec : merged.values()){
            String nameLower = spec.name().toLowerCase(Locale.ROOT);
            String descLower = spec.description().toLowerCase(Locale.ROOT);
            int rank = -1;
            if(q.isEmpty() || nameLower.startsWith(q)){
                rank = 0;
            }else if(nameLower.contains(q) || descLower.contains(q)){
                rank = 1;
            }
            if(rank < 0) continue;

            String insert = spec.takesArg() ? ("/" + spec.name() + " ") : ("/" + spec.name());
            String display = "/" + spec.name() + (spec.usage().isEmpty() ? "" : " " + spec.usage());
            Suggestion s = new Suggestion(insert, display, spec.description(), !spec.takesArg(), spec.takesArg());
            ranked.add(new Ranked(rank, idx++, s));
        }

        ranked.sort(Comparator.comparingInt(Ranked::rank).thenComparingInt(Ranked::order));
        return takeTop(ranked, maxResults);
    }

    private static List<Suggestion> suggestModels(String q, Seq<ModelInfo> models, int maxResults){
        if(models == null || models.isEmpty()) return List.of();
        List<Ranked> ranked = new ArrayList<>();
        int idx = 0;
        for(ModelInfo m : models){
            if(m == null || !m.enabled()) continue;
            String full = m.fullId();
            String fullLower = full.toLowerCase(Locale.ROOT);
            String idLower = m.id().toLowerCase(Locale.ROOT);
            String nameLower = m.name().toLowerCase(Locale.ROOT);
            int rank = -1;
            if(q.isEmpty() || idLower.startsWith(q) || fullLower.startsWith(q)){
                rank = 0;
            }else if(fullLower.contains(q) || nameLower.contains(q)){
                rank = 1;
            }
            if(rank < 0) continue;

            String desc = m.contextLimit() > 0
                ? ("ctx " + (m.contextLimit() / 1000) + "k / out " + (m.outputLimit() / 1000) + "k")
                : m.name();
            ranked.add(new Ranked(rank, idx++, new Suggestion("/model " + full, full, desc, true, false)));
        }
        ranked.sort(Comparator.comparingInt(Ranked::rank).thenComparingInt(Ranked::order));
        return takeTop(ranked, maxResults);
    }

    private static List<Suggestion> suggestAgents(String q, Seq<AgentInfo> agents, int maxResults){
        if(agents == null || agents.isEmpty()) return List.of();
        List<Ranked> ranked = new ArrayList<>();
        int idx = 0;
        for(AgentInfo a : agents){
            if(a == null || a.hidden()) continue;
            String idLower = a.id().toLowerCase(Locale.ROOT);
            String nameLower = a.name().toLowerCase(Locale.ROOT);
            int rank = -1;
            if(q.isEmpty() || idLower.startsWith(q) || nameLower.startsWith(q)){
                rank = 0;
            }else if(idLower.contains(q) || nameLower.contains(q)){
                rank = 1;
            }
            if(rank < 0) continue;

            String display = a.name() + " (" + a.id() + ")";
            String desc = (a.description() == null || a.description().isBlank()) ? a.mode() : a.description();
            ranked.add(new Ranked(rank, idx++, new Suggestion("/agent " + a.id(), display, desc, true, false)));
        }
        ranked.sort(Comparator.comparingInt(Ranked::rank).thenComparingInt(Ranked::order));
        return takeTop(ranked, maxResults);
    }

    private static List<Suggestion> takeTop(List<Ranked> ranked, int maxResults){
        int n = Math.min(maxResults, ranked.size());
        List<Suggestion> out = new ArrayList<>(n);
        for(int i = 0; i < n; i++){
            out.add(ranked.get(i).suggestion());
        }
        return out;
    }
}
