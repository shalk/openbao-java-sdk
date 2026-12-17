package io.github.shalk.openbao;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/** AppRole authentication, independent of any token already configured on the client. */
public final class AuthClient {
    private final OpenBaoClient client;

    AuthClient(OpenBaoClient client) {
        this.client = client;
    }

    public AppRoleLogin loginAppRole(String roleId, String secretId) throws OpenBaoException {
        return loginAppRole("approle", roleId, secretId);
    }

    public AppRoleLogin loginAppRole(String mount, String roleId, String secretId) throws OpenBaoException {
        if (roleId == null || roleId.isEmpty() || secretId == null || secretId.isEmpty()) {
            throw new IllegalArgumentException("Role ID and secret ID are required");
        }
        Map<String, String> body = new LinkedHashMap<>();
        body.put("role_id", roleId);
        body.put("secret_id", secretId);
        HttpTransport.Response response = client.request("POST", "/v1/auth/" + Paths.encode(mount, false) + "/login",
                body, false, true);
        Map<String, Object> auth = JsonCodec.object(JsonCodec.decode(response).get("auth"), response.status);
        Object token = auth.get("client_token");
        Object duration = auth.get("lease_duration");
        Object renewable = auth.get("renewable");
        if (!(token instanceof String) || ((String) token).isEmpty() || !(duration instanceof BigDecimal)
                || !(renewable instanceof Boolean)) {
            throw JsonCodec.invalidResponse(response.status);
        }
        long seconds;
        try {
            seconds = ((BigDecimal) duration).longValueExact();
        } catch (ArithmeticException e) {
            throw JsonCodec.invalidResponse(response.status);
        }
        if (seconds < 0) {
            throw JsonCodec.invalidResponse(response.status);
        }
        return new AppRoleLogin((String) token, seconds, (Boolean) renewable);
    }
}
