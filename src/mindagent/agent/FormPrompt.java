package mindagent.agent;

import java.util.List;
import java.util.Objects;

public final class FormPrompt{
    private final String id;
    private final String sessionId;
    private final String title;
    private final List<FormField> fields;

    public FormPrompt(
        String id,
        String sessionId,
        String title,
        List<FormField> fields
    ){
        this.id = id;
        this.sessionId = sessionId;
        this.title = title;
        this.fields = fields;
    }

    public String id(){ return id; }
    public String sessionId(){ return sessionId; }
    public String title(){ return title; }
    public List<FormField> fields(){ return fields; }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof FormPrompt other)) return false;
        return Objects.equals(id, other.id)
            && Objects.equals(sessionId, other.sessionId)
            && Objects.equals(title, other.title)
            && Objects.equals(fields, other.fields);
    }

    @Override
    public int hashCode(){
        return Objects.hash(id, sessionId, title, fields);
    }

    @Override
    public String toString(){
        return "FormPrompt[id=" + id + ", sessionId=" + sessionId + ", title=" + title + ", fields=" + fields + "]";
    }

    public static final class FormField{
        private final String name;
        private final String label;
        private final String type;
        private final List<String> options;
        private final boolean required;

        public FormField(
            String name,
            String label,
            String type,
            List<String> options,
            boolean required
        ){
            this.name = name;
            this.label = label;
            this.type = type;
            this.options = options;
            this.required = required;
        }

        public String name(){ return name; }
        public String label(){ return label; }
        public String type(){ return type; }
        public List<String> options(){ return options; }
        public boolean required(){ return required; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof FormField other)) return false;
            return required == other.required
                && Objects.equals(name, other.name)
                && Objects.equals(label, other.label)
                && Objects.equals(type, other.type)
                && Objects.equals(options, other.options);
        }

        @Override
        public int hashCode(){
            return Objects.hash(name, label, type, options, required);
        }

        @Override
        public String toString(){
            return "FormField[name=" + name + ", label=" + label + ", type=" + type
                + ", options=" + options + ", required=" + required + "]";
        }
    }
}
