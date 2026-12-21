package mindagent.ui;

import arc.Core;
import arc.Events;
import mindagent.MindAgentMod;
import mindustry.Vars;
import mindustry.game.EventType;
import mindustry.gen.Icon;

/**
 * Isolated client-only bootstrap helper so {@link MindAgentMod} never imports
 * {@code arc.scene.*} or {@code mindustry.ui.*} on dedicated headless servers.
 */
public final class ClientUiBootstrap{
    private static AgentPanel installedPanel;

    private ClientUiBootstrap(){}

    public static void install(MindAgentMod mod){
        if(installedPanel != null || Core.scene == null) return;
        AgentPanel panel = new AgentPanel(
            mod.backend(),
            mod.config(),
            mod.mcpServer(),
            mod.toolRegistry(),
            mod.bridge(),
            mod.contextProvider()
        );
        panel.setOpenSettingsAction(() -> MindAgentSettingsCategory.showDirectDialog(mod, panel));
        panel.build(Core.scene.root);
        installedPanel = panel;

        MindAgentSettingsCategory.register(mod, panel);

        if(Vars.ui != null && Vars.ui.menufrag != null){
            Vars.ui.menufrag.addButton("MindAgent", Icon.terminal, panel::showExpanded);
            Events.fire(new EventType.ResizeEvent());
        }
    }
}
