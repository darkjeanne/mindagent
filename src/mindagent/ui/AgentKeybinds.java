package mindagent.ui;

import arc.Core;
import arc.input.KeyCode;
import arc.scene.Element;
import arc.scene.ui.TextField;
import mindagent.config.AgentConfig;
import mindustry.Vars;

/**
 * Global hotkey polling, rebindable toggle key lookup, and focus guard rules for {@link AgentPanel}.
 */
public final class AgentKeybinds{
    private AgentKeybinds(){}

    public static KeyCode resolveToggleKey(AgentConfig config){
        String raw = config == null ? "f9" : config.toggleKeyName();
        if(raw == null || raw.trim().isEmpty()) return KeyCode.f9;
        String trimmed = raw.trim();
        try{
            KeyCode direct = KeyCode.valueOf(trimmed);
            if(direct != null && direct != KeyCode.unknown) return direct;
        }catch(IllegalArgumentException ignored){
        }
        for(KeyCode kc : KeyCode.all){
            if(kc != null && kc != KeyCode.unknown && kc.name().equalsIgnoreCase(trimmed)){
                return kc;
            }
        }
        return KeyCode.f9;
    }

    public static String displayKeyName(AgentConfig config){
        KeyCode kc = resolveToggleKey(config);
        return kc.value != null && !kc.value.trim().isEmpty() ? kc.value : kc.name().toUpperCase();
    }

    public static boolean isCtrlDown(){
        return Core.input != null
            && (Core.input.keyDown(KeyCode.controlLeft) || Core.input.keyDown(KeyCode.controlRight));
    }

    public static boolean isShiftDown(){
        return Core.input != null
            && (Core.input.keyDown(KeyCode.shiftLeft) || Core.input.keyDown(KeyCode.shiftRight));
    }

    public static boolean isVanillaOverlayActive(){
        if(Vars.ui == null) return false;
        boolean chatOpen = Vars.ui.chatfrag != null && Vars.ui.chatfrag.shown();
        boolean consoleOpen = Vars.ui.consolefrag != null && Vars.ui.consolefrag.shown();
        return chatOpen || consoleOpen;
    }

    public static boolean isExternalTextFieldFocused(Element panelRoot){
        if(Core.scene == null) return false;
        Element focus = Core.scene.getKeyboardFocus();
        if(!(focus instanceof TextField)) return false;
        return panelRoot == null || !focus.isDescendantOf(panelRoot);
    }

    public static void pollGlobalHotkeys(AgentPanel panel, AgentConfig config){
        if(Core.input == null || Core.scene == null || panel == null) return;
        if(isVanillaOverlayActive()) return;

        KeyCode toggleKey = resolveToggleKey(config);
        if(Core.input.keyTap(toggleKey) && !isExternalTextFieldFocused(panel)){
            if(isShiftDown()){
                panel.resetPositions();
            }else if(isCtrlDown()){
                panel.toggleExpanded();
            }else{
                panel.toggleCompact();
            }
            return;
        }

        if(panel.isOpen() && Core.input.keyTap(KeyCode.escape)){
            if(panel.consumeEscape()) return;
            Element focus = Core.scene.getKeyboardFocus();
            if(focus != null && focus.isDescendantOf(panel)){
                Core.scene.setKeyboardFocus(null);
            }else{
                panel.hidePanel();
            }
        }
    }
}
