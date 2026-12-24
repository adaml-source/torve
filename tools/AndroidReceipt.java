// Read-only decoder for signed Android artifacts. Invoked by android_build_receipt.py.
// Never emit raw AGP metadata (it contains repository URLs), manifest or tool output.
import com.android.aapt.Resources;
import com.android.apksig.ApkVerifier;
import com.android.tools.build.libraries.metadata.AppDependencies;
import com.google.gson.Gson;
import com.google.protobuf.TextFormat;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.jar.*;

class AndroidReceipt {
    static String safe(String value) {
        if (!value.matches("[\\w.+-]+")) throw new IllegalArgumentException();
        return value;
    }

    static String fingerprint(java.security.cert.Certificate signer) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(signer.getEncoded());
        return HexFormat.of().formatHex(bytes);
    }

    static Map<String,Object> graph(AppDependencies data) {
        var nodes = new ArrayList<Object>();
        var edges = new TreeMap<Integer,List<Integer>>();
        var modules = new TreeMap<String,List<Integer>>();
        for (var item : data.getLibraryList()) {
            var m = item.getMavenLibrary();
            String coordinate = safe(m.getGroupId()) + ":" + safe(m.getArtifactId()) + ":" + safe(m.getVersion());
            byte[] digest = item.getDigests().getSha256().toByteArray();
            if (digest.length != 32 && digest.length != 0) throw new IllegalArgumentException();
            // The AGP graph includes platforms and other entries without an artifact digest.
            nodes.add(Map.of("coordinate", coordinate, "sha256", HexFormat.of().formatHex(digest)));
        }
        for (var row : data.getLibraryDependenciesList()) {
            if (edges.put(row.getLibraryIndex(), row.getLibraryDepIndexList()) != null)
                throw new IllegalArgumentException();
        }
        for (var row : data.getModuleDependenciesList()) {
            modules.put(safe(row.getModuleName()), row.getDependencyIndexList());
        }
        if (nodes.isEmpty() || edges.isEmpty() || modules.isEmpty()) throw new IllegalArgumentException();
        edges.keySet().forEach(nodes::get);
        edges.values().forEach(row -> row.forEach(nodes::get));
        modules.values().forEach(row -> row.forEach(nodes::get));
        return Map.of("nodes", nodes, "edges", edges, "modules", modules);
    }

    static Map<String,Object> inspect(Path path, boolean bundle) throws Exception {
        var result = new TreeMap<String,Object>();
        var signers = new TreeSet<String>();
        if (bundle) {
            try (var jar = new JarFile(path.toFile(), true)) {
                for (var entry : Collections.list(jar.entries())) {
                    if (entry.isDirectory() || entry.getName().matches("(?i)META-INF/(MANIFEST\\.MF|[^/]+\\.(SF|RSA|DSA|EC))"))
                        continue;
                    try (var in = jar.getInputStream(entry)) {
                        in.transferTo(OutputStream.nullOutputStream()); // JarFile verifies on complete read
                    }
                    var signatures = entry.getCodeSigners();
                    if (signatures == null || signatures.length != 1) throw new SecurityException();
                    signers.add(fingerprint(signatures[0].getSignerCertPath().getCertificates().get(0)));
                }
                var manifest = jar.getJarEntry("base/manifest/AndroidManifest.xml");
                var root = Resources.XmlNode.parseFrom(jar.getInputStream(manifest)).getElement();
                for (var a : root.getAttributeList()) {
                    if (a.getName().equals("package")) result.put("package", safe(a.getValue()));
                    if (a.getName().equals("versionCode"))
                        result.put("version_code", a.getCompiledItem().getPrim().getIntDecimalValue());
                }
                var deps = jar.getJarEntry("BUNDLE-METADATA/com.android.tools.build.libraries/dependencies.pb");
                result.put("dependencies", graph(AppDependencies.parseFrom(jar.getInputStream(deps))));
            }
        } else {
            var check = new ApkVerifier.Builder(path.toFile()).build().verify();
            if (!check.isVerified()) throw new SecurityException();
            for (var signer : check.getSignerCertificates()) signers.add(fingerprint(signer));
        }
        if (signers.size() != 1) throw new SecurityException();
        result.put("signer_certificate_sha256", signers.first());
        return result;
    }

    public static void main(String[] args) {
        try {
            var result = inspect(Path.of(args[0]), args[0].endsWith(".aab"));
            if (args.length == 2) {
                var data = AppDependencies.newBuilder();
                TextFormat.getParser().merge(Files.readString(Path.of(args[1])), data);
                var supplemental = graph(data.build());
                var embedded = result.putIfAbsent("dependencies", supplemental);
                if (embedded != null && !embedded.equals(supplemental)) throw new IllegalArgumentException();
            }
            System.out.println(new Gson().toJson(result));
        } catch (Exception e) {
            System.err.println("Receipt signature, identity or graph check failed.");
            System.exit(1);
        }
    }
}
