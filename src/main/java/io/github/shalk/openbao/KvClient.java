package io.github.shalk.openbao;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Operations bound to one KV mount and engine version. */
public final class KvClient {
    private final OpenBaoClient client;
    private final String mountPath;
    private final boolean versioned;

    KvClient(OpenBaoClient client, String mount, boolean versioned) {
        this.client = client;
        this.mountPath = "/v1/" + mount + "/";
        this.versioned = versioned;
    }

    /** Reads the latest secret as immutable, typed JSON data. */
    public Map<String, Object> read(String path) throws OpenBaoException {
        HttpTransport.Response response = client.request("GET", dataPath(path), null, true, true);
        Map<String, Object> data = JsonCodec.object(JsonCodec.decode(response).get("data"), response.status);
        return versioned ? JsonCodec.object(data.get("data"), response.status) : data;
    }

    /** Writes a secret, creating a new version on KV v2. */
    public void write(String path, Map<String, ?> data) throws OpenBaoException {
        if (data == null) {
            throw new IllegalArgumentException("Secret data is required");
        }
        client.request("POST", dataPath(path), versioned ? Collections.singletonMap("data", data) : data, true, false);
    }

    /** Lists immediate keys. Pass an empty path for the mount root. */
    public List<String> list(String path) throws OpenBaoException {
        String route = mountPath + (versioned ? "metadata/" : "") + Paths.encode(path, true) + "?list=true";
        HttpTransport.Response response = client.request("GET", route, null, true, true);
        Object keys = JsonCodec.object(JsonCodec.decode(response).get("data"), response.status).get("keys");
        if (!(keys instanceof List<?>)) {
            throw JsonCodec.invalidResponse(response.status);
        }
        List<String> result = new ArrayList<>();
        for (Object key : (List<?>) keys) {
            if (!(key instanceof String)) {
                throw JsonCodec.invalidResponse(response.status);
            }
            result.add((String) key);
        }
        return Collections.unmodifiableList(result);
    }

    /** Deletes the secret on v1; soft-deletes only the latest version on v2. */
    public void delete(String path) throws OpenBaoException {
        client.request("DELETE", dataPath(path), null, true, false);
    }

    private String dataPath(String path) {
        return mountPath + (versioned ? "data/" : "") + Paths.encode(path, false);
    }
}
