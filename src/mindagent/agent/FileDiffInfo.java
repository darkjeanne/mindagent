package mindagent.agent;

import java.util.Objects;

public final class FileDiffInfo{
    private final String file;
    private final String status;
    private final int additions;
    private final int deletions;
    private final String patch;

    public FileDiffInfo(
        String file,
        String status,
        int additions,
        int deletions,
        String patch
    ){
        this.file = file;
        this.status = status;
        this.additions = additions;
        this.deletions = deletions;
        this.patch = patch;
    }

    public String file(){ return file; }
    public String status(){ return status; }
    public int additions(){ return additions; }
    public int deletions(){ return deletions; }
    public String patch(){ return patch; }

    @Override
    public boolean equals(Object o){
        if(this == o) return true;
        if(!(o instanceof FileDiffInfo other)) return false;
        return additions == other.additions
            && deletions == other.deletions
            && Objects.equals(file, other.file)
            && Objects.equals(status, other.status)
            && Objects.equals(patch, other.patch);
    }

    @Override
    public int hashCode(){
        return Objects.hash(file, status, additions, deletions, patch);
    }

    @Override
    public String toString(){
        return "FileDiffInfo[file=" + file + ", status=" + status
            + ", additions=" + additions + ", deletions=" + deletions + ", patch=" + patch + "]";
    }
}
