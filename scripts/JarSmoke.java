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
import java.util.HashMap;
import java.util.Map;
import java.util.jar.JarFile;

/** Consumer smoke test: compile and run using the SDK JAR and its declared runtime dependencies. */
public final class JarSmoke {
    public static void main(String[] args) throws Exception {
        verifyJar(args[0]);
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
        System.out.println("SDK JAR verified on Java " + System.getProperty("java.version"));
    }

    private static void verifyJar(String path) throws Exception {
        try (JarFile jar = new JarFile(path)) {
            if (jar.getJarEntry("META-INF/LICENSE") == null
                    || jar.stream().anyMatch(entry -> entry.getName().startsWith("org/apache/hc/")
                            || entry.getName().startsWith("org/slf4j/")
                            || entry.getName().startsWith("com/eclipsesource/json/"))) {
                throw new AssertionError("SDK JAR must contain only SDK classes and its license");
            }
            if (jar.getJarEntry("META-INF/maven/io.github.shalk/openbao-java-sdk/pom.xml") == null) {
                throw new AssertionError("SDK JAR must contain its POM");
            }
            for (String required : new String[]{"org.apache.httpcomponents.client5:httpclient5:compile",
                    "com.eclipsesource.minimal-json:minimal-json:compile",
                    "org.slf4j:slf4j-api:provided"}) {
                if (!pomDependencies(jar).containsKey(required)) {
                    throw new AssertionError("SDK POM must declare " + required);
                }
            }
            if (pomDependencies(jar).containsKey("org.slf4j:slf4j-nop:runtime")) {
                throw new AssertionError("SDK POM must not declare slf4j-nop");
            }
        }
    }

    private static Map<String, String> pomDependencies(JarFile jar) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try (InputStream stream = jar.getInputStream(
                jar.getJarEntry("META-INF/maven/io.github.shalk/openbao-java-sdk/pom.xml"))) {
            NodeList dependencies = factory.newDocumentBuilder().parse(stream).getElementsByTagName("dependency");
            Map<String, String> result = new HashMap<>();
            for (int i = 0; i < dependencies.getLength(); i++) {
                Element dependency = (Element) dependencies.item(i);
                String group = text(dependency, "groupId");
                String artifact = text(dependency, "artifactId");
                String scope = text(dependency, "scope");
                result.put(group + ":" + artifact + ":" + (scope.isEmpty() ? "compile" : scope), scope);
            }
            return result;
        }
    }

    private static String text(Element parent, String tag) {
        NodeList nodes = parent.getElementsByTagName(tag);
        return nodes.getLength() == 0 ? "" : nodes.item(0).getTextContent().trim();
    }
}
