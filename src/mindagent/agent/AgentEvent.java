package mindagent.agent;

import java.util.Objects;

public interface AgentEvent{

    final class StateChanged implements AgentEvent{
        private final AgentBackend.ConnectionState state;
        private final String detail;

        public StateChanged(AgentBackend.ConnectionState state, String detail){
            this.state = state;
            this.detail = detail;
        }

        public AgentBackend.ConnectionState state(){ return state; }
        public String detail(){ return detail; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof StateChanged other)) return false;
            return Objects.equals(state, other.state) && Objects.equals(detail, other.detail);
        }

        @Override
        public int hashCode(){ return Objects.hash(state, detail); }

        @Override
        public String toString(){
            return "StateChanged[state=" + state + ", detail=" + detail + "]";
        }
    }

    final class TextDelta implements AgentEvent{
        private final String sessionId;
        private final String messageId;
        private final String delta;

        public TextDelta(String sessionId, String messageId, String delta){
            this.sessionId = sessionId;
            this.messageId = messageId;
            this.delta = delta;
        }

        public String sessionId(){ return sessionId; }
        public String messageId(){ return messageId; }
        public String delta(){ return delta; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof TextDelta other)) return false;
            return Objects.equals(sessionId, other.sessionId)
                && Objects.equals(messageId, other.messageId)
                && Objects.equals(delta, other.delta);
        }

        @Override
        public int hashCode(){ return Objects.hash(sessionId, messageId, delta); }

        @Override
        public String toString(){
            return "TextDelta[sessionId=" + sessionId + ", messageId=" + messageId + ", delta=" + delta + "]";
        }
    }

    final class ThinkingDelta implements AgentEvent{
        private final String sessionId;
        private final String messageId;
        private final String delta;

        public ThinkingDelta(String sessionId, String messageId, String delta){
            this.sessionId = sessionId;
            this.messageId = messageId;
            this.delta = delta;
        }

        public String sessionId(){ return sessionId; }
        public String messageId(){ return messageId; }
        public String delta(){ return delta; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof ThinkingDelta other)) return false;
            return Objects.equals(sessionId, other.sessionId)
                && Objects.equals(messageId, other.messageId)
                && Objects.equals(delta, other.delta);
        }

        @Override
        public int hashCode(){ return Objects.hash(sessionId, messageId, delta); }

        @Override
        public String toString(){
            return "ThinkingDelta[sessionId=" + sessionId + ", messageId=" + messageId + ", delta=" + delta + "]";
        }
    }

    final class ToolCallUpdated implements AgentEvent{
        private final String sessionId;
        private final String callId;
        private final String toolName;
        private final String status;
        private final String argsSummary;
        private final String output;
        private final long durationMs;

        public ToolCallUpdated(
            String sessionId,
            String callId,
            String toolName,
            String status,
            String argsSummary,
            String output,
            long durationMs
        ){
            this.sessionId = sessionId;
            this.callId = callId;
            this.toolName = toolName;
            this.status = status;
            this.argsSummary = argsSummary;
            this.output = output;
            this.durationMs = durationMs;
        }

        public String sessionId(){ return sessionId; }
        public String callId(){ return callId; }
        public String toolName(){ return toolName; }
        public String status(){ return status; }
        public String argsSummary(){ return argsSummary; }
        public String output(){ return output; }
        public long durationMs(){ return durationMs; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof ToolCallUpdated other)) return false;
            return durationMs == other.durationMs
                && Objects.equals(sessionId, other.sessionId)
                && Objects.equals(callId, other.callId)
                && Objects.equals(toolName, other.toolName)
                && Objects.equals(status, other.status)
                && Objects.equals(argsSummary, other.argsSummary)
                && Objects.equals(output, other.output);
        }

        @Override
        public int hashCode(){
            return Objects.hash(sessionId, callId, toolName, status, argsSummary, output, durationMs);
        }

        @Override
        public String toString(){
            return "ToolCallUpdated[sessionId=" + sessionId + ", callId=" + callId
                + ", toolName=" + toolName + ", status=" + status
                + ", argsSummary=" + argsSummary + ", output=" + output
                + ", durationMs=" + durationMs + "]";
        }
    }

    final class PermissionRequested implements AgentEvent{
        private final PermissionRequest request;

        public PermissionRequested(PermissionRequest request){
            this.request = request;
        }

        public PermissionRequest request(){ return request; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof PermissionRequested other)) return false;
            return Objects.equals(request, other.request);
        }

        @Override
        public int hashCode(){ return Objects.hash(request); }

        @Override
        public String toString(){
            return "PermissionRequested[request=" + request + "]";
        }
    }

    final class FormRequested implements AgentEvent{
        private final FormPrompt form;

        public FormRequested(FormPrompt form){
            this.form = form;
        }

        public FormPrompt form(){ return form; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof FormRequested other)) return false;
            return Objects.equals(form, other.form);
        }

        @Override
        public int hashCode(){ return Objects.hash(form); }

        @Override
        public String toString(){
            return "FormRequested[form=" + form + "]";
        }
    }

    final class UsageUpdated implements AgentEvent{
        private final String sessionId;
        private final long inputTokens;
        private final long outputTokens;
        private final long reasoningTokens;
        private final double costUsd;

        public UsageUpdated(
            String sessionId,
            long inputTokens,
            long outputTokens,
            long reasoningTokens,
            double costUsd
        ){
            this.sessionId = sessionId;
            this.inputTokens = inputTokens;
            this.outputTokens = outputTokens;
            this.reasoningTokens = reasoningTokens;
            this.costUsd = costUsd;
        }

        public String sessionId(){ return sessionId; }
        public long inputTokens(){ return inputTokens; }
        public long outputTokens(){ return outputTokens; }
        public long reasoningTokens(){ return reasoningTokens; }
        public double costUsd(){ return costUsd; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof UsageUpdated other)) return false;
            return inputTokens == other.inputTokens
                && outputTokens == other.outputTokens
                && reasoningTokens == other.reasoningTokens
                && Double.compare(costUsd, other.costUsd) == 0
                && Objects.equals(sessionId, other.sessionId);
        }

        @Override
        public int hashCode(){
            return Objects.hash(sessionId, inputTokens, outputTokens, reasoningTokens, costUsd);
        }

        @Override
        public String toString(){
            return "UsageUpdated[sessionId=" + sessionId + ", inputTokens=" + inputTokens
                + ", outputTokens=" + outputTokens + ", reasoningTokens=" + reasoningTokens
                + ", costUsd=" + costUsd + "]";
        }
    }

    final class TurnFinished implements AgentEvent{
        private final String sessionId;
        private final String messageId;
        private final boolean aborted;

        public TurnFinished(String sessionId, String messageId, boolean aborted){
            this.sessionId = sessionId;
            this.messageId = messageId;
            this.aborted = aborted;
        }

        public String sessionId(){ return sessionId; }
        public String messageId(){ return messageId; }
        public boolean aborted(){ return aborted; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof TurnFinished other)) return false;
            return aborted == other.aborted
                && Objects.equals(sessionId, other.sessionId)
                && Objects.equals(messageId, other.messageId);
        }

        @Override
        public int hashCode(){ return Objects.hash(sessionId, messageId, aborted); }

        @Override
        public String toString(){
            return "TurnFinished[sessionId=" + sessionId + ", messageId=" + messageId + ", aborted=" + aborted + "]";
        }
    }

    final class ErrorOccurred implements AgentEvent{
        private final String sessionId;
        private final String messageId;
        private final String error;

        public ErrorOccurred(String sessionId, String messageId, String error){
            this.sessionId = sessionId;
            this.messageId = messageId;
            this.error = error;
        }

        public String sessionId(){ return sessionId; }
        public String messageId(){ return messageId; }
        public String error(){ return error; }

        @Override
        public boolean equals(Object o){
            if(this == o) return true;
            if(!(o instanceof ErrorOccurred other)) return false;
            return Objects.equals(sessionId, other.sessionId)
                && Objects.equals(messageId, other.messageId)
                && Objects.equals(error, other.error);
        }

        @Override
        public int hashCode(){ return Objects.hash(sessionId, messageId, error); }

        @Override
        public String toString(){
            return "ErrorOccurred[sessionId=" + sessionId + ", messageId=" + messageId + ", error=" + error + "]";
        }
    }
}
