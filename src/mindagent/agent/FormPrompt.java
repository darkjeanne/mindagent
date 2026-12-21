package mindagent.agent;

import java.util.List;

public record FormPrompt(
    String id,
    String sessionId,
    String title,
    List<FormField> fields
){
    public record FormField(
        String name,
        String label,
        String type,
        List<String> options,
        boolean required
    ){}
}
