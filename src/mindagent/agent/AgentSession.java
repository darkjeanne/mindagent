package mindagent.agent;

import java.util.Objects;

public final class AgentSession{
    private final String id;
    private final String title;
    private final String workspaceDir;
    private final String model;
    private final String agent;
    private final long inputTokens;
    private final long outputTokens;
    private final long reasoningTokens;
    private final double costUsd;

    public AgentSession(
        String id,
        String title,
        String workspaceDir,
        String model,
        String agent,
        long inputTokens,
        long outputTokens,
        long reasoningTokens,
        double costUsd
    ){
        this.id = id;
        this.title = title;
        this.workspaceDir = workspaceDir;
        this.model = model;
        this.agent = agent;
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
        this.reasoningTokens = reasoningTokens;
        this.costUsd = costUsd;
    }

    public AgentSession(String id, String title, String workspaceDir, String model){
        this(id, title, workspaceDir, model, "", 0L, 0L, 0L, 0d);
    }

    public String id(){ return id; }
    public String title(){ return title; }
    public String workspaceDir(){ return workspaceDir; }
    public String model(){ return model; }
    public String agent(){ return agent; }
    public long inputTokens(){ return inputTokens; }
    public long outputTokens(){ return outputTokens; }
    public long reasoningTokens(){ return reasoningTokens; }
    public double costUsd(){ return costUsd; }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof AgentSession other)) return false;
        return inputTokens == other.inputTokens
            && outputTokens == other.outputTokens
            && reasoningTokens == other.reasoningTokens
            && Double.compare(costUsd, other.costUsd) == 0
            && Objects.equals(id, other.id)
            && Objects.equals(title, other.title)
            && Objects.equals(workspaceDir, other.workspaceDir)
            && Objects.equals(model, other.model)
            && Objects.equals(agent, other.agent);
    }

    @Override
    public int hashCode(){
        return Objects.hash(id, title, workspaceDir, model, agent, inputTokens, outputTokens, reasoningTokens, costUsd);
    }

    @Override
    public String toString(){
        return "AgentSession[id=" + id + ", title=" + title + ", workspaceDir=" + workspaceDir
            + ", model=" + model + ", agent=" + agent
            + ", inputTokens=" + inputTokens + ", outputTokens=" + outputTokens
            + ", reasoningTokens=" + reasoningTokens + ", costUsd=" + costUsd + "]";
    }
}
