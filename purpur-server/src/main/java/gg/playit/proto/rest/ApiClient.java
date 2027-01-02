package gg.playit.proto.rest;

import com.google.gson.Gson;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public class ApiClient {
    public static final Gson GSON = new Gson();
    private final HttpClient httpClient = HttpClient.newHttpClient();

    private String agentKey = null;

    public void shutdown() {
        httpClient.shutdownNow();
    }

    public void setAgentKey(String agentKey) {
        this.agentKey = agentKey;
    }

    public Object claimSetup(String code, String agent_type, String version) throws IOException, InterruptedException {
        return claimPost("https://api.playit.gg/claim/setup", new ClaimSetupRequest(code, agent_type, version),
                ClaimSetupResponse.class, ClaimSetupError.class);
    }

    public Object claimExchange(String code) throws IOException, InterruptedException {
        return claimPost("https://api.playit.gg/claim/exchange", new ClaimExchangeRequest(code),
                ClaimExchangeResponse.class, ClaimExchangeError.class);
    }

    private Object claimPost(String url, Object parameters, Class<?> successClass, Class<?> failClass)
            throws IOException, InterruptedException {
        var req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(parameters)))
                .setHeader("Content-Type", "application/json")
                .build();
        var resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        return decodeClaimResponse(resp.statusCode(), resp.body(), successClass, failClass);
    }

    static Object decodeClaimResponse(int status, String body, Class<?> successClass, Class<?> failClass)
            throws ClaimFailure {
        if (status < 200 || status >= 300) throw new ClaimFailure(ClaimFailure.Reason.HTTP);
        try {
            var parsed = GSON.fromJson(body, GenericRestResult.class);
            if (parsed == null || parsed.status == null || parsed.data == null) {
                throw new ClaimFailure(ClaimFailure.Reason.RESPONSE);
            }
            Object result = parsed.specialize(successClass, failClass);
            if (result == null) throw new ClaimFailure(ClaimFailure.Reason.RESPONSE);
            return result;
        } catch (RuntimeException malformed) {
            throw new ClaimFailure(ClaimFailure.Reason.RESPONSE);
        }
    }

    public Object agentsRoutingGet() throws IOException, InterruptedException {
        var req = HttpRequest.newBuilder(URI.create("https://api.playit.gg/agents/routing/get"))
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .setHeader("Content-Type", "application/json")
                .setHeader("Authorization", "Agent-Key " + agentKey)
                .build();
        var resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        var parsed = GSON.fromJson(resp.body(), GenericRestResult.class);
        return parsed.specialize(AgentRoutingGetResponse.class, AgentRoutingGetError.class);
    }

    public Object agentsRundata() throws IOException, InterruptedException {
        var req = HttpRequest.newBuilder(URI.create("https://api.playit.gg/agents/rundata"))
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .setHeader("Content-Type", "application/json")
                .setHeader("Authorization", "Agent-Key " + agentKey)
                .build();
        var resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        var parsed = GSON.fromJson(resp.body(), GenericRestResult.class);
        return parsed.specialize(AgentRundataResponse.class, String.class);
    }

    public Object protoRegister(ProtoRegisterRequest request) throws IOException, InterruptedException {
        var req = HttpRequest.newBuilder(URI.create("https://api.playit.gg/proto/register"))
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(request)))
                .setHeader("Content-Type", "application/json")
                .setHeader("Authorization", "Agent-Key " + agentKey)
                .build();
        var resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        var parsed = GSON.fromJson(resp.body(), GenericRestResult.class);
        return parsed.specialize(ProtoRegisterResponse.class, String.class);
    }

    public Object tunnelsCreate(TunnelsCreateRequest request) throws IOException, InterruptedException {
        var stringified = GSON.toJson(request);
        var req = HttpRequest.newBuilder(URI.create("https://api.playit.gg/tunnels/create"))
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString(stringified))
                .setHeader("Content-Type", "application/json")
                .setHeader("Authorization", "Agent-Key " + agentKey)
                .build();
        var resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        var parsed = GSON.fromJson(resp.body(), GenericRestResult.class);
        return parsed.specialize(TunnelsCreateResponse.class, String.class);
    }
}
