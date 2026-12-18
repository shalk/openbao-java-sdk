import com.sun.net.httpserver.HttpServer;
import io.github.shalk.openbao.OpenBaoClient;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/** Standalone consumer: compile and run using only the published-style SDK JAR and the JDK. */
public final class JarSmoke {
    public static void main(String[] args) throws Exception {
        verifyPom(args[0]);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/smoke/data/example", exchange -> {
            byte[] body = "{\"data\":{\"data\":{\"message\":\"works\"}}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try {
            URI address = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            Object value = OpenBaoClient.builder(address).build().kvV2("smoke").read("example").get("message");
            if (!"works".equals(value)) {
                throw new AssertionError("SDK JAR did not read the expected secret");
            }
        } finally {
            server.stop(0);
        }
        System.out.println("Standalone SDK JAR verified on Java " + System.getProperty("java.version"));
    }

    private static void verifyPom(String path) throws Exception {
        try (JarFile jar = new JarFile(path)) {
            JarEntry pom = jar.getJarEntry("META-INF/maven/io.github.shalk/openbao-java-sdk/pom.xml");
            if (pom == null || jar.getJarEntry("META-INF/LICENSE-minimal-json.txt") == null
                    || jar.getJarEntry("META-INF/LICENSE-slf4j.txt") == null
                    || jar.getJarEntry("META-INF/LICENSE") == null || jar.getJarEntry("META-INF/NOTICE") == null) {
                throw new AssertionError("SDK JAR must contain its POM and bundled licenses and notices");
            }
            if (jar.getJarEntry("io/github/shalk/openbao/internal/http/hc/client5/http/impl/classic/HttpClients.class") == null
                    || jar.getJarEntry("io/github/shalk/openbao/internal/json/Json.class") == null
                    || jar.stream().anyMatch(entry -> entry.getName().startsWith("org/apache/hc/")
                            || entry.getName().startsWith("org/slf4j/")
                            || entry.getName().startsWith("com/eclipsesource/json/"))) {
                throw new AssertionError("Bundled dependencies must be present only in relocated packages");
            }
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            try (InputStream stream = jar.getInputStream(pom)) {
                NodeList dependencies = factory.newDocumentBuilder().parse(stream).getElementsByTagName("dependency");
                for (int i = 0; i < dependencies.getLength(); i++) {
                    NodeList scopes = ((Element) dependencies.item(i)).getElementsByTagName("scope");
                    if (scopes.getLength() != 1 || !"test".equals(scopes.item(0).getTextContent().trim())) {
                        throw new AssertionError("SDK POM must not declare consumer dependencies");
                    }
                }
            }
        }
    }
}
