package mindagent.agent;

public record FileDiffInfo(
    String file,
    String status,
    int additions,
    int deletions,
    String patch
){}
