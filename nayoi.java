import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import java.util.jar.*;
import java.util.stream.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class nayoi {

    static final String RESET  = "\u001B[0m";
    static final String BOLD   = "\u001B[1m";
    static final String DIM    = "\u001B[2m";
    static final String RED    = "\u001B[31m";
    static final String GREEN  = "\u001B[32m";
    static final String YELLOW = "\u001B[33m";
    static final String CYAN   = "\u001B[36m";
    static final String BLUE   = "\u001B[34m";
    static final String PURPLE = "\u001B[35m";

    static final Path HOME        = Paths.get(System.getProperty("user.home"));
    static final Path NCACHE      = HOME.resolve(".nayoi").resolve("cache");
    static final Path SRC         = Paths.get("src");
    static final Path BUILD       = Paths.get("build");
    static final Path CLASSES     = BUILD.resolve("classes");
    static final Path LIBS        = BUILD.resolve("libs");
    static final Path CFG         = Paths.get("nayoi.json");
    static final Path VERFILE     = Paths.get("versions.txt");
    static final Path STAMPS      = BUILD.resolve(".nayoi-stamps");

    static final int  CONNECT_TIMEOUT = 10_000;
    static final int  READ_TIMEOUT    = 60_000;
    static final long DEBOUNCE_MS     = 1_000;

    static LinkedHashMap<String, String> VERSIONS = new LinkedHashMap<String, String>();

    static String  name        = "MyPlugin";
    static String  version     = "1.0.0";
    static String  main        = "com.example.Main";
    static String  description = "";
    static String  author      = "";
    static String  website     = "";
    static String  prefix      = "";
    static String  load        = "POSTWORLD";
    static String  defPerm     = "op";
    static String  mcVer       = "1.20.4";
    static String  apiVer      = "1.20";
    static String  server      = "paper";
    static String  lang        = "java";
    static String  javaVer     = detectJavaVersion();
    static String  type        = "plugin";
    static boolean shadow      = false;
    static boolean genExample  = true;
    static boolean watch       = false;

    static List<String>              depend      = new ArrayList<String>();
    static List<String>              softdepend  = new ArrayList<String>();
    static List<String>              loadbefore  = new ArrayList<String>();
    static List<Map<String, String>> commands    = new ArrayList<Map<String, String>>();
    static List<Map<String, String>> permissions = new ArrayList<Map<String, String>>();
    static List<String>              mavenDeps   = new ArrayList<String>();

    static String serverJar = "paper.jar";
    static String serverMem = "2G";
    static String rconHost  = "localhost";
    static int    rconPort  = 25575;
    static String rconPass  = "";

    static Path JAR;

    public static void main(String[] args) throws Exception {
        setupConsole();
        loadVersions();
        printBanner();

        if (args.length == 0) {
            printHelp();
            return;
        }

        String command = args[0];

        switch (command) {
            case "--init":        initProject("plugin"); return;
            case "--init-mod":    initProject("mod");    return;
            case "--clean":       clean();               return;
            case "--versions":    printVersionList();    return;
            case "--cache-clear": clearCache();          return;
            case "--help":        printHelp();           return;
            case "new": {
                String projectName = args.length > 1 ? args[1] : null;
                if (projectName == null) { log(RED, "Usage: java nayoi new <ProjectName>"); return; }
                quickNew(projectName, args);
                return;
            }
            case "add": {
                if (args.length < 2) { log(RED, "Usage: java nayoi add <dep>  or  java nayoi add gson"); return; }
                addDependency(args[1]);
                return;
            }
        }

        Set<String> flags = new HashSet<String>(Arrays.asList(args));

        if (flags.contains("--run"))    { loadCfg(); runServer();       return; }
        if (flags.contains("--dev"))    { loadCfg(); startDevMode();    return; }
        if (flags.contains("--reload")) { loadCfg(); buildThenReload(); return; }

        watch = flags.contains("--watch");
        loadCfg();

        JAR = BUILD.resolve(slug(name) + "-" + version + ".jar");
        Files.createDirectories(CLASSES);
        Files.createDirectories(LIBS);

        runBuild(flags.contains("--full"));
        if (watch) startWatch();
    }

    static String detectJavaVersion() {
        String ver = System.getProperty("java.version", "17");
        if (ver.startsWith("1.")) {
            String[] parts = ver.split("\\.");
            return parts.length > 1 ? parts[1] : "8";
        }
        int dot = ver.indexOf(".");
        return dot > 0 ? ver.substring(0, dot) : ver;
    }

    static void setupConsole() {
        try {
            PrintStream utf8out = new PrintStream(System.out, true, "UTF-8");
            System.setOut(utf8out);
        } catch (Exception ignored) {}
    }

    static void loadCfg() throws Exception {
        if (!Files.exists(CFG)) log(YELLOW, "nayoi.json not found -- run:  java nayoi --init");
        else                    loadConfig();
    }

    static void runBuild(boolean full) throws Exception {
        long t0 = System.currentTimeMillis();
        section("Building " + BOLD + name + " v" + version + RESET + "  MC " + mcVer);

        progress("API cache     ", 0, 5);
        fetchAPI();
        fetchMavenDeps();

        progress("Compiling     ", 1, 5);
        boolean cfgChanged = didCfgChange();
        int count = compileIncremental(full || cfgChanged);
        if (count == 0 && genExample) {
            generateExample();
            compileIncremental(true);
        }

        progress("plugin.yml    ", 3, 5);
        writePluginYml();
        copyResources();

        progress("Packaging     ", 4, 5);
        buildJar();
        saveConfigStamp();

        progress("Done          ", 5, 5);
        System.out.println();
        log(GREEN, BOLD + "Built in " + (System.currentTimeMillis() - t0) + " ms");
        printSummary();
    }

    static boolean didCfgChange() throws Exception {
        if (!Files.exists(CFG)) return false;
        Map<String, Long> stamps = loadStamps();
        Long saved  = stamps.get("__cfg__");
        long actual = Files.getLastModifiedTime(CFG).toMillis();
        if (saved == null || !saved.equals(actual)) {
            log(YELLOW, "nayoi.json changed -- forcing full compile.");
            return true;
        }
        return false;
    }

    static void saveConfigStamp() throws Exception {
        if (!Files.exists(CFG)) return;
        Map<String, Long> stamps = loadStamps();
        stamps.put("__cfg__", Files.getLastModifiedTime(CFG).toMillis());
        saveStamps(stamps);
    }

    static void fetchAPI() throws Exception {
        String label, repoBase, group, artifact, cacheKey;
        String sv = server.toLowerCase();
        if (sv.equals("spigot")) {
            label    = "Spigot API " + mcVer;
            repoBase = "https://hub.spigotmc.org/nexus/content/repositories/snapshots";
            group    = "org/spigotmc/spigot-api";
            artifact = "spigot-api";
            cacheKey = "spigot/" + mcVer + "/spigot-api.jar";
        } else if (sv.equals("folia")) {
            label    = "Folia API " + mcVer;
            repoBase = "https://repo.papermc.io/repository/maven-public";
            group    = "dev/folia/folia-api";
            artifact = "folia-api";
            cacheKey = "folia/" + mcVer + "/folia-api.jar";
        } else {
            label    = "Paper API " + mcVer;
            repoBase = "https://repo.papermc.io/repository/maven-public";
            group    = "io/papermc/paper/paper-api";
            artifact = "paper-api";
            cacheKey = "paper/" + mcVer + "/paper-api.jar";
        }

        Path cached = NCACHE.resolve(cacheKey);
        Path local  = LIBS.resolve(Paths.get(cacheKey).getFileName().toString());
        if (!Files.exists(cached)) {
            Files.createDirectories(cached.getParent());
            String snapshotVer = mcVer + "-R0.1-SNAPSHOT";
            String url = resolveSnapshotUrl(repoBase, group, artifact, snapshotVer);
            download(url, cached, label);
        } else {
            log(DIM + GREEN, "  cache hit  " + label);
        }
        if (!Files.exists(local)) Files.copy(cached, local);

        if (lang.equals("kotlin")) {
            Path kc = NCACHE.resolve("kotlin/kotlin-stdlib-1.9.23.jar");
            Path kl = LIBS.resolve("kotlin-stdlib.jar");
            if (!Files.exists(kc)) {
                Files.createDirectories(kc.getParent());
                download("https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/1.9.23/kotlin-stdlib-1.9.23.jar",
                        kc, "Kotlin stdlib");
            }
            if (!Files.exists(kl)) Files.copy(kc, kl);
        }
    }

    static void fetchMavenDeps() throws Exception {
        for (String dep : mavenDeps) {
            String[] parts = dep.split(":");
            if (parts.length < 3) { log(YELLOW, "Invalid dep: " + dep); continue; }
            String group    = parts[0].replace('.', '/');
            String artifact = parts[1];
            String ver      = parts[2];
            String jar      = artifact + "-" + ver + ".jar";
            String url      = "https://repo1.maven.org/maven2/" + group + "/" + artifact + "/" + ver + "/" + jar;
            String cacheKey = "maven/" + parts[0] + "/" + artifact + "/" + ver + "/" + jar;
            Path cached     = NCACHE.resolve(cacheKey);
            Path local      = LIBS.resolve(jar);
            if (!Files.exists(cached)) { Files.createDirectories(cached.getParent()); download(url, cached, artifact + " " + ver); }
            else log(DIM + GREEN, "  cache hit  " + artifact + " " + ver);
            if (!Files.exists(local)) Files.copy(cached, local);
        }
    }

    static void download(String url, Path target, String label) throws Exception {
        log(CYAN, "Downloading " + label + "...");
        try {
            URLConnection conn = new URI(url).toURL().openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            InputStream in = conn.getInputStream();
            try { Files.copy(in, target); } finally { in.close(); }
            log(GREEN, "Got " + label + " (" + Files.size(target) / 1024 + " KB)");
        } catch (Exception e) {
            Files.deleteIfExists(target);
            log(RED, "Failed: " + label + " -- " + e.getMessage());
            throw e;
        }
    }

    static String resolveSnapshotUrl(String repoBase, String group, String artifact, String snapshotVer) {
        try {
            String metaUrl = repoBase + "/" + group + "/" + snapshotVer + "/maven-metadata.xml";
            URLConnection conn = new URI(metaUrl).toURL().openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            InputStream in = conn.getInputStream();
            StringBuilder sb = new StringBuilder();
            byte[] buf = new byte[4096];
            int n;
            try { while ((n = in.read(buf)) != -1) sb.append(new String(buf, 0, n, "UTF-8")); }
            finally { in.close(); }
            String xml = sb.toString();
            String ts  = extractXml(xml, "timestamp");
            String bn  = extractXml(xml, "buildNumber");
            if (ts != null && bn != null) {
                String tsVer = snapshotVer.replace("SNAPSHOT", ts + "-" + bn);
                return repoBase + "/" + group + "/" + snapshotVer + "/" + artifact + "-" + tsVer + ".jar";
            }
        } catch (Exception e) {
            log(YELLOW, "Could not resolve snapshot metadata, trying direct URL...");
        }
        return repoBase + "/" + group + "/" + snapshotVer + "/" + artifact + "-" + snapshotVer + ".jar";
    }

    static String extractXml(String xml, String tag) {
        String open  = "<" + tag + ">";
        String close = "</" + tag + ">";
        int s = xml.lastIndexOf(open);
        int e = xml.lastIndexOf(close);
        if (s < 0 || e < 0 || e < s) return null;
        return xml.substring(s + open.length(), e).trim();
    }

    static int compileIncremental(boolean full) throws Exception {
        final String ext = lang.equals("kotlin") ? ".kt" : ".java";
        if (!Files.exists(SRC)) return 0;

        final Map<String, Long> stamps    = loadStamps();
        final List<String>      toCompile = new ArrayList<String>();
        final Map<String, Long> fresh     = new LinkedHashMap<String, Long>();

        Files.walk(SRC).filter(new java.util.function.Predicate<Path>() {
            public boolean test(Path p) { return p.toString().endsWith(ext); }
        }).forEach(new java.util.function.Consumer<Path>() {
            public void accept(Path p) {
                try {
                    long mod = Files.getLastModifiedTime(p).toMillis();
                    fresh.put(p.toString(), mod);
                    Long old = stamps.get(p.toString());
                    if (full || old == null || !old.equals(mod)) toCompile.add(p.toString());
                } catch (Exception ignored) {}
            }
        });

        if (toCompile.isEmpty()) {
            log(GREEN, "Nothing changed -- skipping compile.");
            progress("Compiling     ", 2, 5);
            return 0;
        }

        log(CYAN, "Compiling " + toCompile.size() + "/" + fresh.size() + " file(s)...");

        String cp = buildClasspath();

        if (lang.equals("kotlin")) {
            int threads = Math.max(1, Math.min(Runtime.getRuntime().availableProcessors(), toCompile.size()));
            List<List<String>> batches = partition(toCompile, (int) Math.ceil((double) toCompile.size() / threads));
            ForkJoinPool pool = new ForkJoinPool(threads);
            List<Future<Void>> futures = new ArrayList<Future<Void>>();
            final String finalCp = cp;
            for (final List<String> batch : batches) {
                futures.add(pool.submit(new Callable<Void>() {
                    public Void call() throws Exception { compileBatch(batch, finalCp); return null; }
                }));
            }
            for (Future<Void> f : futures) f.get();
            pool.shutdown();
            log(GREEN, "Compiled " + toCompile.size() + " file(s) on " + threads + " thread(s).");
        } else {
            compileBatch(toCompile, cp);
            log(GREEN, "Compiled " + toCompile.size() + " file(s).");
        }

        Map<String, Long> merged = loadStamps();
        merged.putAll(fresh);
        saveStamps(merged);
        progress("Compiling     ", 2, 5);
        return toCompile.size();
    }

    static String buildClasspath() throws Exception {
        if (!Files.exists(LIBS)) return "";
        StringBuilder sb = new StringBuilder();
        for (Path p : (Iterable<Path>) Files.list(LIBS)::iterator) {
            if (!p.toString().endsWith(".jar")) continue;
            if (sb.length() > 0) sb.append(File.pathSeparator);
            sb.append(p.toString());
        }
        return sb.toString();
    }

    static void compileBatch(List<String> sources, String cp) throws Exception {
        List<String> cmd = new ArrayList<String>();
        if (lang.equals("kotlin")) {
            cmd.add("kotlinc");
            if (!cp.isEmpty()) { cmd.add("-cp"); cmd.add(cp); }
            cmd.add("-d"); cmd.add(CLASSES.toString());
        } else {
            cmd.add("javac");
            cmd.add("--release"); cmd.add(javaVer);
            cmd.add("-implicit:none");
            cmd.add("-encoding"); cmd.add("UTF-8");
            if (!cp.isEmpty()) { cmd.add("-cp"); cmd.add(cp); }
            cmd.add("-d"); cmd.add(CLASSES.toString());
        }
        cmd.addAll(sources);
        Process p  = new ProcessBuilder(cmd).inheritIO().start();
        int     rc = p.waitFor();
        if (rc != 0) { log(RED, "Compile failed (exit " + rc + ")"); System.exit(rc); }
    }

    static Map<String, Long> loadStamps() {
        Map<String, Long> m = new LinkedHashMap<String, Long>();
        if (!Files.exists(STAMPS)) return m;
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(STAMPS.toFile()), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                String[] p = line.split("=", 2);
                if (p.length == 2) {
                    try { m.put(p[0], Long.parseLong(p[1])); } catch (NumberFormatException ignored) {}
                }
            }
            br.close();
        } catch (Exception ignored) {}
        return m;
    }

    static void saveStamps(Map<String, Long> stamps) throws Exception {
        Files.createDirectories(STAMPS.getParent());
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Long> e : stamps.entrySet())
            sb.append(e.getKey()).append("=").append(e.getValue()).append("\n");
        writeFile(STAMPS, sb.toString());
    }

    static <T> List<List<T>> partition(List<T> list, int size) {
        List<List<T>> parts = new ArrayList<List<T>>();
        for (int i = 0; i < list.size(); i += size)
            parts.add(list.subList(i, Math.min(i + size, list.size())));
        return parts;
    }

    static void writePluginYml() throws Exception {
        Path resYml = SRC.resolve("resources").resolve("plugin.yml");
        Path out    = CLASSES.resolve("plugin.yml");
        if (Files.exists(resYml)) {
            Files.copy(resYml, out, StandardCopyOption.REPLACE_EXISTING);
            log(GREEN, "Used plugin.yml from src/resources/");
            return;
        }
        StringBuilder y = new StringBuilder();
        y.append("name: ").append(name).append("\n");
        y.append("version: ").append(version).append("\n");
        y.append("main: ").append(main).append("\n");
        y.append("api-version: '").append(apiVer).append("'\n");
        if (!description.trim().isEmpty()) y.append("description: '").append(description).append("'\n");
        if (!author.trim().isEmpty())      y.append("author: ").append(author).append("\n");
        if (!website.trim().isEmpty())     y.append("website: ").append(website).append("\n");
        if (!prefix.trim().isEmpty())      y.append("prefix: ").append(prefix).append("\n");
        if (!load.trim().isEmpty())        y.append("load: ").append(load).append("\n");
        if (!depend.isEmpty())             y.append("depend: ").append(depend).append("\n");
        if (!softdepend.isEmpty())         y.append("softdepend: ").append(softdepend).append("\n");
        if (!loadbefore.isEmpty())         y.append("loadbefore: ").append(loadbefore).append("\n");
        if (!commands.isEmpty()) {
            y.append("commands:\n");
            for (Map<String, String> cmd : commands) {
                y.append("  ").append(cmd.containsKey("name") ? cmd.get("name") : "cmd").append(":\n");
                if (cmd.containsKey("description")) y.append("    description: ").append(cmd.get("description")).append("\n");
                if (cmd.containsKey("usage"))       y.append("    usage: ").append(cmd.get("usage")).append("\n");
                if (cmd.containsKey("permission"))  y.append("    permission: ").append(cmd.get("permission")).append("\n");
                if (cmd.containsKey("aliases")) {
                    y.append("    aliases: [");
                    String[] al = cmd.get("aliases").split(",");
                    for (int i = 0; i < al.length; i++) {
                        if (i > 0) y.append(", ");
                        y.append(al[i].trim());
                    }
                    y.append("]\n");
                }
            }
        }
        if (!permissions.isEmpty()) {
            y.append("permissions:\n");
            for (Map<String, String> perm : permissions) {
                y.append("  ").append(perm.containsKey("name") ? perm.get("name") : "perm").append(":\n");
                if (perm.containsKey("description")) y.append("    description: '").append(perm.get("description")).append("'\n");
                if (perm.containsKey("default"))     y.append("    default: ").append(perm.get("default")).append("\n");
            }
        }
        writeFile(out, y.toString());
        log(GREEN, "Generated plugin.yml");
    }

    static void copyResources() throws Exception {
        final Path res = SRC.resolve("resources");
        if (!Files.exists(res)) return;
        Files.walk(res).filter(new java.util.function.Predicate<Path>() {
            public boolean test(Path p) { return !Files.isDirectory(p); }
        }).forEach(new java.util.function.Consumer<Path>() {
            public void accept(Path p) {
                String rel = res.relativize(p).toString();
                if (rel.equals("plugin.yml")) return;
                try {
                    Path dest = CLASSES.resolve(rel);
                    Files.createDirectories(dest.getParent());
                    Files.copy(p, dest, StandardCopyOption.REPLACE_EXISTING);
                    log(GREEN, "Copied: " + rel);
                } catch (Exception e) { e.printStackTrace(); }
            }
        });
    }

    static void buildJar() throws Exception {
        Manifest mf = new Manifest();
        mf.getMainAttributes().putValue("Manifest-Version", "1.0");
        mf.getMainAttributes().putValue("Built-By", "nayoi");
        mf.getMainAttributes().putValue("Plugin-Version", version);
        mf.getMainAttributes().putValue("MC-Version", mcVer);

        final Set<String>     written = new HashSet<String>();
        final JarOutputStream jar     = new JarOutputStream(new FileOutputStream(JAR.toFile()), mf);
        try {
            Files.walk(CLASSES).filter(new java.util.function.Predicate<Path>() {
                public boolean test(Path p) { return !Files.isDirectory(p); }
            }).forEach(new java.util.function.Consumer<Path>() {
                public void accept(Path p) {
                    String entry = CLASSES.relativize(p).toString().replace("\\", "/");
                    if (!written.add(entry)) return;
                    try {
                        JarEntry je = new JarEntry(entry);
                        je.setTime(0);
                        jar.putNextEntry(je);
                        Files.copy(p, jar);
                        jar.closeEntry();
                    } catch (Exception e) { e.printStackTrace(); }
                }
            });

            if (shadow && Files.exists(LIBS)) {
                for (Path lib : (Iterable<Path>) Files.list(LIBS)::iterator) {
                    if (!lib.toString().endsWith(".jar")) continue;
                    JarInputStream jis = new JarInputStream(new FileInputStream(lib.toFile()));
                    try {
                        JarEntry e;
                        while ((e = jis.getNextJarEntry()) != null) {
                            if (e.isDirectory()) continue;
                            String n = e.getName();
                            if (n.startsWith("META-INF/"))     continue;
                            if (n.equals("module-info.class")) continue;
                            if (n.endsWith(".SF") || n.endsWith(".RSA") || n.endsWith(".DSA")) continue;
                            if (!written.add(n)) continue;
                            JarEntry je = new JarEntry(n);
                            je.setTime(0);
                            jar.putNextEntry(je);
                            copyStream(jis, jar);
                            jar.closeEntry();
                        }
                    } catch (Exception ex) {
                        log(YELLOW, "shade warning: " + ex.getMessage());
                    } finally {
                        jis.close();
                    }
                }
                log(GREEN, "Shaded all libs");
            }
        } finally {
            jar.close();
        }
        log(GREEN, "Jar: " + JAR + " (" + Files.size(JAR) / 1024 + " KB)");
    }

    static void copyStream(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
    }

    static void runServer() throws Exception {
        if (!Files.exists(Paths.get(serverJar))) {
            log(YELLOW, "server jar not found: " + serverJar);
            log(YELLOW, "set \"server-jar\" in nayoi.json");
            return;
        }
        writeFile(Paths.get("eula.txt"), "eula=true\n");
        section("Starting  " + serverJar);
        new ProcessBuilder("java", "-Xms" + serverMem, "-Xmx" + serverMem,
                "-XX:+UseG1GC", "-jar", serverJar, "--nogui")
                .inheritIO().start().waitFor();
    }

    static void startDevMode() throws Exception {
        section("Dev Mode  --  build + server + watch + auto-reload");

        if (!Files.exists(Paths.get(serverJar))) {
            log(YELLOW, "server jar not found: " + serverJar);
            log(YELLOW, "Set \"server-jar\" in nayoi.json or drop paper.jar here.");
            return;
        }

        if (rconPass.trim().isEmpty()) {
            log(YELLOW, "RCON password is empty -- auto-reload won't work.");
            log(YELLOW, "Add rcon-password to nayoi.json and enable rcon in server.properties.");
        }

        JAR = BUILD.resolve(slug(name) + "-" + version + ".jar");
        Files.createDirectories(CLASSES);
        Files.createDirectories(LIBS);
        Files.createDirectories(Paths.get("plugins"));
        writeFile(Paths.get("eula.txt"), "eula=true\n");

        log(CYAN, "First build before server starts...");
        runBuild(false);
        copyJarToPlugins();

        log(CYAN, "Starting server in background...");
        final Process serverProcess = new ProcessBuilder(
                "java",
                "-Xms" + serverMem, "-Xmx" + serverMem,
                "-XX:+UseG1GC",
                "-jar", serverJar,
                "--nogui"
        ).inheritIO().start();

        Runtime.getRuntime().addShutdownHook(new Thread() {
            public void run() {
                if (serverProcess.isAlive()) {
                    log(YELLOW, "Shutting down server...");
                    serverProcess.destroy();
                }
            }
        });

        log(GREEN, "Server started.");
        log(CYAN, "Watching src/ for changes... (Ctrl+C to stop)");

        WatchService watcher = FileSystems.getDefault().newWatchService();
        registerAll(SRC, watcher);

        final ScheduledExecutorService debouncer    = Executors.newSingleThreadScheduledExecutor();
        final ScheduledFuture<?>[]     scheduled    = { null };

        while (serverProcess.isAlive()) {
            WatchKey key = watcher.poll(200, TimeUnit.MILLISECONDS);
            if (key == null) continue;

            Path    watchedDir = (Path) key.watchable();
            boolean relevant   = false;

            for (WatchEvent<?> event : key.pollEvents()) {
                Path changed = watchedDir.resolve((Path) event.context());
                if (isInsideBuild(changed)) continue;

                if (event.kind() == StandardWatchEventKinds.ENTRY_CREATE && Files.isDirectory(changed)) {
                    try { registerAll(changed, watcher); } catch (Exception ignored) {}
                }

                String fname = changed.toString();
                if (fname.endsWith(".java") || fname.endsWith(".kt") || fname.endsWith(".yml") || fname.endsWith(".json")) {
                    relevant = true;
                }
            }

            key.reset();

            if (relevant) {
                if (scheduled[0] != null && !scheduled[0].isDone()) scheduled[0].cancel(false);
                scheduled[0] = debouncer.schedule(new Runnable() {
                    public void run() {
                        log(YELLOW, "Change detected -- rebuilding...");
                        try {
                            runBuild(false);
                            copyJarToPlugins();
                            if (!rconPass.trim().isEmpty()) {
                                log(CYAN, "Sending reload confirm via RCON...");
                                sendRcon(rconHost, rconPort, rconPass, "reload confirm");
                                log(GREEN, "Plugin reloaded.");
                            } else {
                                log(YELLOW, "Set rcon-password in nayoi.json for auto-reload.");
                            }
                        } catch (Exception e) {
                            log(RED, "Build error: " + e.getMessage());
                        }
                    }
                }, DEBOUNCE_MS, TimeUnit.MILLISECONDS);
            }
        }

        debouncer.shutdownNow();
        log(YELLOW, "Server stopped. Dev mode exiting.");
    }

    static boolean isInsideBuild(Path p) {
        try { return p.toAbsolutePath().startsWith(BUILD.toAbsolutePath()); }
        catch (Exception e) { return false; }
    }

    static void copyJarToPlugins() throws Exception {
        if (JAR == null || !Files.exists(JAR)) return;
        Path dest = Paths.get("plugins", JAR.getFileName().toString());
        Files.createDirectories(dest.getParent());
        Files.copy(JAR, dest, StandardCopyOption.REPLACE_EXISTING);
        log(GREEN, "Copied -> " + dest);
    }

    static void buildThenReload() throws Exception {
        JAR = BUILD.resolve(slug(name) + "-" + version + ".jar");
        Files.createDirectories(CLASSES);
        Files.createDirectories(LIBS);
        runBuild(false);
        copyJarToPlugins();
        if (!rconPass.trim().isEmpty()) {
            log(CYAN, "Sending /reload confirm via RCON...");
            sendRcon(rconHost, rconPort, rconPass, "reload confirm");
        } else {
            log(YELLOW, "Set rcon-password in nayoi.json to auto-reload.");
        }
    }

    static void sendRcon(String host, int port, String password, String command) throws Exception {
        java.net.Socket sock = new java.net.Socket(host, port);
        try {
            OutputStream out = sock.getOutputStream();
            InputStream  in  = sock.getInputStream();
            out.write(rconPacket(1, 3, password)); out.flush(); readBytes(in, 14);
            out.write(rconPacket(2, 2, command));  out.flush(); readBytes(in, 12);
            log(GREEN, "RCON: /" + command);
        } catch (Exception e) {
            log(RED, "RCON failed: " + e.getMessage());
        } finally {
            sock.close();
        }
    }

    static void readBytes(InputStream in, int n) throws IOException {
        byte[] buf = new byte[n];
        int off = 0;
        while (off < n) {
            int read = in.read(buf, off, n - off);
            if (read == -1) break;
            off += read;
        }
    }

    static byte[] rconPacket(int id, int type, String payload) throws Exception {
        byte[] body = payload.getBytes("UTF-8");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream      d = new DataOutputStream(b);
        d.writeInt(Integer.reverseBytes(10 + body.length));
        d.writeInt(Integer.reverseBytes(id));
        d.writeInt(Integer.reverseBytes(type));
        d.write(body); d.write(0); d.write(0);
        return b.toByteArray();
    }

    static void addDependency(String dep) throws Exception {
        if (!Files.exists(CFG)) { log(RED, "nayoi.json not found. Run --init first."); return; }
        String resolved = resolveDependencyShorthand(dep);
        String[] parts = resolved.split(":");
        if (parts.length < 3) {
            log(RED, "Invalid format. Use groupId:artifactId:version");
            log(YELLOW, "Example: java nayoi add com.google.code.gson:gson:2.10.1");
            return;
        }
        loadConfig();
        if (mavenDeps.contains(resolved)) { log(YELLOW, resolved + " is already in nayoi.json"); return; }
        String raw      = readFile(CFG);
        String depEntry = "\"" + resolved + "\"";
        String oldEmpty = "\"dependencies\": []";
        String newEmpty = "\"dependencies\": [" + depEntry + "]";
        if (raw.contains(oldEmpty)) {
            raw = raw.replace(oldEmpty, newEmpty);
        } else {
            int arrStart = raw.indexOf("\"dependencies\": [");
            if (arrStart >= 0) {
                int bracketOpen  = raw.indexOf('[', arrStart);
                int bracketClose = JsonDoc.closeOf(raw, bracketOpen, '[', ']');
                if (bracketClose > bracketOpen) {
                    String existing = raw.substring(bracketOpen + 1, bracketClose).trim();
                    String inserted = existing.isEmpty() ? depEntry : existing + ",\n    " + depEntry;
                    raw = raw.substring(0, bracketOpen + 1) + "\n    " + inserted + "\n  " + raw.substring(bracketClose);
                }
            } else { log(RED, "Could not find 'dependencies' array in nayoi.json."); return; }
        }
        writeFile(CFG, raw);
        log(GREEN, "Added: " + resolved);
        log(CYAN, "Run  java nayoi  to build with the new dependency.");
    }

    static String resolveDependencyShorthand(String input) {
        Map<String, String> known = new LinkedHashMap<String, String>();
        known.put("gson",         "com.google.code.gson:gson:2.10.1");
        known.put("guava",        "com.google.guava:guava:33.1.0-jre");
        known.put("commons-lang", "org.apache.commons:commons-lang3:3.14.0");
        known.put("hikari",       "com.zaxxer:HikariCP:5.1.0");
        known.put("mysql",        "com.mysql:mysql-connector-j:8.3.0");
        known.put("sqlite",       "org.xerial:sqlite-jdbc:3.45.1.0");
        known.put("postgresql",   "org.postgresql:postgresql:42.7.3");
        known.put("mongodb",      "org.mongodb:mongodb-driver-sync:5.0.0");
        known.put("jackson",      "com.fasterxml.jackson.core:jackson-databind:2.17.0");
        known.put("jedis",        "redis.clients:jedis:5.1.2");
        known.put("adventure",    "net.kyori:adventure-api:4.17.0");
        known.put("commodore",    "me.lucko:commodore:2.2");
        String low = input.toLowerCase();
        if (known.containsKey(low)) {
            String resolved = known.get(low);
            log(CYAN, "Resolved '" + input + "' -> " + resolved);
            return resolved;
        }
        return input;
    }

    static void quickNew(String projectName, String[] args) throws Exception {
        loadVersions();
        section("Quick new project: " + projectName);
        String  pVer    = "1.0.0";
        String  pAuthor = "";
        String  pMain   = "com.example." + projectName.replaceAll("[^A-Za-z0-9]", "");
        String  pLang   = "java";
        String  pMcVer  = "1.20.4";
        String  pApiVer = "1.20";
        String  pServer = "paper";
        boolean pShadow = false;
        for (int i = 2; i < args.length; i++) {
            String a = args[i];
            if (a.startsWith("--version="))  pVer    = a.substring(10);
            if (a.startsWith("--author="))   pAuthor = a.substring(9);
            if (a.startsWith("--main="))     pMain   = a.substring(7);
            if (a.startsWith("--lang="))     pLang   = a.substring(7);
            if (a.startsWith("--mc="))       pMcVer  = a.substring(5);
            if (a.startsWith("--server="))   pServer = a.substring(9);
            if (a.equals("--shadow"))        pShadow = true;
            if (a.equals("--kotlin"))        pLang   = "kotlin";
        }
        if (VERSIONS.containsKey(pMcVer)) pApiVer = VERSIONS.get(pMcVer);
        Path root = Paths.get(slug(projectName));
        if (Files.exists(root)) { log(YELLOW, "Directory already exists: " + root); return; }
        Files.createDirectories(root);
        writeFile(root.resolve("nayoi.json"),
                buildConfigJson(projectName, pVer, pMain, pAuthor, pLang, pMcVer, pApiVer, pServer, pShadow, "plugin", ""));
        writeFile(root.resolve("versions.txt"), defaultVersionsTxt());
        writeFile(root.resolve(".gitignore"), "build/\n*.class\n.nayoi-stamps\n");
        String pkg  = pMain.contains(".") ? pMain.substring(0, pMain.lastIndexOf('.')).replace('.', '/') : "";
        String cls  = pMain.contains(".") ? pMain.substring(pMain.lastIndexOf('.') + 1) : pMain;
        Path srcDir = root.resolve("src").resolve(pkg);
        Path resDir = root.resolve("src").resolve("resources");
        Files.createDirectories(srcDir);
        Files.createDirectories(resDir);
        writePluginFiles(srcDir, resDir, projectName, pVer, pMain, pkg, cls, pLang, pApiVer);
        System.out.println();
        log(GREEN, BOLD + "Project ready -> ./" + root + "/");
        log(CYAN,  "  cd " + root);
        log(CYAN,  "  java ../nayoi.java              (build)");
        log(CYAN,  "  java ../nayoi.java --dev         (build + run + watch)");
        System.out.println();
    }

    static void generateExample() throws Exception {
        String pkg = main.contains(".") ? main.substring(0, main.lastIndexOf('.')).replace('.', '/') : "";
        String cls = main.contains(".") ? main.substring(main.lastIndexOf('.') + 1) : main;
        Path   dir = SRC.resolve(pkg);
        Files.createDirectories(dir);
        String ext = lang.equals("kotlin") ? ".kt" : ".java";
        Path   f   = dir.resolve(cls + ext);
        if (Files.exists(f)) return;
        if (lang.equals("kotlin")) {
            writeFile(f,
                "package " + pkg.replace('/', '.') + "\n\n" +
                "import org.bukkit.plugin.java.JavaPlugin\n\n" +
                "class " + cls + " : JavaPlugin() {\n\n" +
                "    override fun onEnable() { logger.info(\"" + name + " v" + version + " enabled!\") }\n" +
                "    override fun onDisable() { logger.info(\"" + name + " disabled.\") }\n}\n");
        } else {
            String pkgDecl = pkg.isEmpty() ? "" : "package " + pkg.replace('/', '.') + ";\n\n";
            writeFile(f,
                pkgDecl +
                "import org.bukkit.plugin.java.JavaPlugin;\n\n" +
                "public class " + cls + " extends JavaPlugin {\n\n" +
                "    @Override\n    public void onEnable() { getLogger().info(\"" + name + " v" + version + " enabled!\"); }\n" +
                "    @Override\n    public void onDisable() { getLogger().info(\"" + name + " disabled.\"); }\n}\n");
        }
        log(YELLOW, "Generated: " + f);
    }

    static void initProject(String projectType) throws Exception {
        Scanner sc = new Scanner(System.in, "UTF-8");
        section("New " + projectType + " project");

        String pName = promptUntilValid(sc, "Project name", "MyPlugin", new String[]{"Must contain at least one letter."}, new String[]{".*[a-zA-Z].*"});

        String pVer = promptUntilValid(sc, "Version", "1.0.0", new String[]{"Must be like 1.0.0"}, new String[]{"[0-9]+\\.[0-9]+(\\.[0-9]+)?(-.*)?$"});

        String pAuthor = prompt(sc, "Author", "");

        String defaultMain = "com.example." + pName.replaceAll("[^A-Za-z0-9]", "");
        String pMain = promptUntilValid(sc, "Main class", defaultMain, new String[]{"Must be a full class name like com.example.MyPlugin"}, new String[]{"[a-z][a-z0-9]*(\\.[a-zA-Z][a-zA-Z0-9]*)+$"});

        String pLang = promptUntilValid(sc, "Language (java/kotlin)", "java", new String[]{"Must be java or kotlin"}, new String[]{"java|kotlin"});

        String pMcVer  = "1.20.4";
        String pApiVer = "1.20";

        if (!projectType.equals("mod")) {
            List<String> vlist = new ArrayList<String>(VERSIONS.keySet());
            System.out.println();
            for (int i = 0; i < vlist.size(); i++) {
                String num = String.valueOf(i + 1);
                String pad = num.length() == 1 ? " " : "";
                System.out.print("  " + pad + num + ". " + vlist.get(i));
                boolean lastCol = (i + 1) % 4 == 0;
                boolean lastItem = (i + 1) == vlist.size();
                if (lastCol || lastItem) System.out.println();
                else System.out.print("      ");
            }
            System.out.println();
            String vc = prompt(sc, "MC version (number or e.g. 1.20.4)", "1");
            int idx = 0;
            if (VERSIONS.containsKey(vc.trim())) {
                pMcVer  = vc.trim();
                pApiVer = VERSIONS.get(pMcVer);
            } else {
                try { idx = Integer.parseInt(vc.trim()) - 1; } catch (Exception ignored) {}
                idx     = Math.max(0, Math.min(idx, vlist.size() - 1));
                pMcVer  = vlist.get(idx);
                pApiVer = VERSIONS.get(pMcVer);
            }
        }

        String  pServer = promptUntilValid(sc, "Server (paper/spigot/folia)", "paper", new String[]{"Must be paper, spigot, or folia"}, new String[]{"paper|spigot|folia"});
        boolean pShadow = prompt(sc, "Shadow jar? (y/n)", "n").equalsIgnoreCase("y");
        String  pDeps   = prompt(sc, "Maven deps (e.g. gson or com.google.code.gson:gson:2.10.1)", "");

        Path root = Paths.get(slug(pName));
        Files.createDirectories(root);
        writeFile(root.resolve("nayoi.json"),
                buildConfigJson(pName, pVer, pMain, pAuthor, pLang, pMcVer, pApiVer, pServer, pShadow, projectType, pDeps));
        writeFile(root.resolve("versions.txt"), defaultVersionsTxt());
        writeFile(root.resolve(".gitignore"), "build/\n*.class\n.nayoi-stamps\n");

        String pkg    = pMain.contains(".") ? pMain.substring(0, pMain.lastIndexOf('.')).replace('.', '/') : "";
        String cls    = pMain.contains(".") ? pMain.substring(pMain.lastIndexOf('.') + 1) : pMain;
        Path srcDir   = root.resolve("src").resolve(pkg);
        Path resDir   = root.resolve("src").resolve("resources");
        Files.createDirectories(srcDir);
        Files.createDirectories(resDir);

        if (projectType.equals("mod")) writeModFiles(srcDir, resDir, pName, pVer, pMain, pkg, cls, pLang);
        else                           writePluginFiles(srcDir, resDir, pName, pVer, pMain, pkg, cls, pLang, pApiVer);

        System.out.println();
        log(GREEN, BOLD + "Project ready -> ./" + root + "/");
        log(CYAN,  "  cd " + root + " && java ../nayoi.java");
        System.out.println();
    }

    static void writePluginFiles(Path srcDir, Path resDir, String pName, String pVer,
            String pMain, String pkg, String cls, String pLang, String pApiVer) throws Exception {
        String ext = pLang.equals("kotlin") ? ".kt" : ".java";
        if (pLang.equals("kotlin")) {
            String pkgLine = pkg.isEmpty() ? "" : "package " + pkg.replace('/', '.') + "\n\n";
            writeFile(srcDir.resolve(cls + ext),
                pkgLine +
                "import org.bukkit.plugin.java.JavaPlugin\n\n" +
                "class " + cls + " : JavaPlugin() {\n\n" +
                "    override fun onEnable() { logger.info(\"" + pName + " v" + pVer + " enabled!\") }\n" +
                "    override fun onDisable() { logger.info(\"" + pName + " disabled.\") }\n}\n");
        } else {
            String pkgDecl = pkg.isEmpty() ? "" : "package " + pkg.replace('/', '.') + ";\n\n";
            writeFile(srcDir.resolve(cls + ext),
                pkgDecl +
                "import org.bukkit.plugin.java.JavaPlugin;\n\n" +
                "public class " + cls + " extends JavaPlugin {\n\n" +
                "    @Override\n    public void onEnable() { getLogger().info(\"" + pName + " v" + pVer + " enabled!\"); }\n" +
                "    @Override\n    public void onDisable() { getLogger().info(\"" + pName + " disabled.\"); }\n}\n");
        }
        writeFile(resDir.resolve("plugin.yml"),
            "name: " + pName + "\nversion: " + pVer + "\nmain: " + pMain + "\napi-version: '" + pApiVer + "'\n");
        writeFile(resDir.resolve("config.yml"),
            "# " + pName + " configuration\nsettings:\n  example-option: true\n");
    }

    static void writeModFiles(Path srcDir, Path resDir, String pName, String pVer,
            String pMain, String pkg, String cls, String pLang) throws Exception {
        log(YELLOW, "Note: Fabric mods need their own toolchain. nayoi generates the scaffold.");
        String ext = pLang.equals("kotlin") ? ".kt" : ".java";
        if (pLang.equals("kotlin")) {
            String pkgLine = pkg.isEmpty() ? "" : "package " + pkg.replace('/', '.') + "\n\n";
            writeFile(srcDir.resolve(cls + ext),
                pkgLine +
                "import net.fabricmc.api.ModInitializer\n\n" +
                "object " + cls + " : ModInitializer {\n" +
                "    const val MOD_ID = \"" + slug(pName) + "\"\n" +
                "    override fun onInitialize() { println(\"[" + pName + "] Initialized\") }\n}\n");
        } else {
            writeFile(srcDir.resolve(cls + ext),
                "package " + pkg.replace('/', '.') + ";\n\n" +
                "import net.fabricmc.api.ModInitializer;\n\n" +
                "public class " + cls + " implements ModInitializer {\n" +
                "    public static final String MOD_ID = \"" + slug(pName) + "\";\n" +
                "    @Override\n    public void onInitialize() { System.out.println(\"[" + pName + "] Initialized\"); }\n}\n");
        }
        writeFile(resDir.resolve("fabric.mod.json"),
            "{\n  \"schemaVersion\": 1,\n  \"id\": \"" + slug(pName) + "\",\n" +
            "  \"version\": \"" + pVer + "\",\n  \"name\": \"" + pName + "\",\n" +
            "  \"entrypoints\": { \"main\": [\"" + pMain + "\"] },\n" +
            "  \"depends\": { \"fabricloader\": \">=0.14.0\", \"minecraft\": \"*\" }\n}\n");
    }

    static void loadVersions() throws Exception {
        String src = Files.exists(VERFILE) ? readFile(VERFILE) : defaultVersionsTxt();
        for (String line : src.split("\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] p = line.split("=", 2);
            if (p.length == 2) VERSIONS.put(p[0].trim(), p[1].trim());
        }
        if (Files.exists(VERFILE)) log(GREEN, "Loaded " + VERSIONS.size() + " versions");
    }

    static void loadConfig() throws Exception {
        String  raw    = readFile(CFG);
        JsonDoc doc    = JsonDoc.parse(raw);
        JsonDoc plugin = doc.obj("plugin");
        JsonDoc build  = doc.obj("build");
        JsonDoc srv    = doc.obj("server");
        JsonDoc rcon   = doc.obj("rcon");

        name        = plugin.str("name",               name);
        version     = plugin.str("version",            version);
        main        = plugin.str("main",               main);
        description = plugin.str("description",        description);
        author      = plugin.str("author",             author);
        website     = plugin.str("website",            website);
        prefix      = plugin.str("prefix",             prefix);
        load        = plugin.str("load",               load);
        defPerm     = plugin.str("default-permission", defPerm);
        mcVer       = plugin.str("mc-version",         mcVer);
        apiVer      = plugin.str("api-version",        apiVer);

        server     = build.str("server",            server);
        lang       = build.str("language",          lang);
        javaVer    = build.str("java-version",      javaVer);
        type       = build.str("type",              type);
        shadow     = build.bool("shadow",           shadow);
        genExample = build.bool("generate-example", genExample);
        watch      = build.bool("watch",            watch);

        serverJar  = srv.str("server-jar",    serverJar);
        serverMem  = srv.str("server-memory", serverMem);

        rconHost   = rcon.str("rcon-host",     rconHost);
        rconPort   = Integer.parseInt(rcon.str("rcon-port", String.valueOf(rconPort)));
        rconPass   = rcon.str("rcon-password", rconPass);

        depend      = doc.arr("depend");
        softdepend  = doc.arr("softdepend");
        loadbefore  = doc.arr("loadbefore");
        mavenDeps   = doc.arr("dependencies");
        commands    = doc.objArr("commands");
        permissions = doc.objArr("permissions");

        main = resolveMainClass(main, name);
        validateConfig();
        log(GREEN, "Loaded nayoi.json");
    }

    static void validateConfig() {
        List<String> errors   = new ArrayList<String>();
        List<String> warnings = new ArrayList<String>();

        if (name.trim().isEmpty())
            errors.add("'name' is empty.");
        else if (name.matches("[a-zA-Z0-9]{2,}") && name.chars().distinct().count() == 1)
            warnings.add("'name' looks like a placeholder: " + name);

        if (!version.matches("[0-9]+\\.[0-9]+(\\.[0-9]+)?(-.*)?"))
            warnings.add("'version' does not look like a valid version (e.g. 1.0.0): " + version);

        String lastSeg = main.contains(".")
                ? main.substring(main.lastIndexOf('.') + 1)
                : main;
        if (main.trim().isEmpty())
            errors.add("'main' is empty.");
        else if (!lastSeg.isEmpty() && Character.isUpperCase(lastSeg.charAt(0)) && main.matches("[a-zA-Z]{2,}") && main.chars().distinct().count() == 1)
            warnings.add("'main' looks like a placeholder: " + main);

        if (!lang.equals("java") && !lang.equals("kotlin"))
            errors.add("'language' must be 'java' or 'kotlin', got: " + lang);

        if (!server.equals("paper") && !server.equals("spigot") && !server.equals("folia"))
            errors.add("'server' must be 'paper', 'spigot', or 'folia', got: " + server);

        for (String dep : mavenDeps) {
            if (!dep.contains(":") || dep.split(":").length < 3)
                errors.add("Invalid dependency format (expected group:artifact:version): " + dep);
        }

        for (String w : warnings) log(YELLOW, "Warning: " + w);

        if (!errors.isEmpty()) {
            log(RED, "nayoi.json has errors -- fix them before building:");
            for (String e : errors) log(RED, "  * " + e);
            System.exit(1);
        }
    }

    static String resolveMainClass(String mainVal, String pluginName) {
        if (mainVal == null || mainVal.trim().isEmpty()) return mainVal;
        String trimmed = mainVal.trim();
        String lastSegment = trimmed.contains(".")
                ? trimmed.substring(trimmed.lastIndexOf('.') + 1)
                : trimmed;
        boolean looksLikePackage = lastSegment.isEmpty()
                || Character.isLowerCase(lastSegment.charAt(0));
        if (looksLikePackage) {
            String className = pluginName.replaceAll("[^A-Za-z0-9]", "");
            if (className.isEmpty()) className = "Main";
            if (!Character.isUpperCase(className.charAt(0)))
                className = Character.toUpperCase(className.charAt(0)) + className.substring(1);
            String fixed = trimmed.endsWith(".") ? trimmed + className : trimmed + "." + className;
            log(YELLOW, "main class looks like a package -- auto-fixed to: " + fixed);
            return fixed;
        }
        return trimmed;
    }


    static class JsonDoc {
        final String src;
        final int    from;
        final int    to;

        JsonDoc(String src, int from, int to) { this.src = src; this.from = from; this.to = to; }

        static JsonDoc parse(String raw) {
            int ob = raw.indexOf('{');
            int cb = ob >= 0 ? closeOf(raw, ob, '{', '}') : raw.length();
            return new JsonDoc(raw, ob >= 0 ? ob : 0, cb);
        }

        JsonDoc obj(String key) {
            int ki = keyPos(key);
            if (ki < 0) return empty();
            int ob = nextNonWs(ki + key.length() + 2);
            if (ob < 0 || src.charAt(ob) != '{') return empty();
            int cb = closeOf(src, ob, '{', '}');
            return cb < 0 ? empty() : new JsonDoc(src, ob, cb);
        }

        String str(String key, String def) {
            int ki = keyPos(key);
            if (ki < 0) return def;
            int ci = src.indexOf(':', ki + key.length() + 2);
            if (ci < 0 || ci > to) return def;
            int i = ci + 1;
            while (i < to && Character.isWhitespace(src.charAt(i))) i++;
            if (i >= to || src.charAt(i) != '"') return def;
            StringBuilder sb = new StringBuilder();
            i++;
            while (i < to) {
                char c = src.charAt(i);
                if (c == '\\' && i + 1 < to) {
                    char e = src.charAt(i + 1);
                    if      (e == '"')  sb.append('"');
                    else if (e == '\\') sb.append('\\');
                    else if (e == 'n')  sb.append('\n');
                    else if (e == 'r')  sb.append('\r');
                    else if (e == 't')  sb.append('\t');
                    else                sb.append(e);
                    i += 2; continue;
                }
                if (c == '"') break;
                sb.append(c); i++;
            }
            String val = sb.toString();
            return val.isEmpty() ? def : val;
        }

        boolean bool(String key, boolean def) {
            int ki = keyPos(key);
            if (ki < 0) return def;
            int ci = src.indexOf(':', ki + key.length() + 2);
            if (ci < 0 || ci > to) return def;
            int i = nextNonWs(ci + 1);
            if (i < 0) return def;
            if (src.startsWith("true",  i)) return true;
            if (src.startsWith("false", i)) return false;
            return def;
        }

        List<String> arr(String key) {
            List<String> res = new ArrayList<String>();
            int ki = keyPos(key);
            if (ki < 0) return res;
            int ob = src.indexOf('[', ki + key.length() + 2);
            if (ob < 0 || ob > to) return res;
            int cb = closeOf(src, ob, '[', ']');
            if (cb < 0) return res;
            int i = ob + 1;
            while (i < cb) {
                while (i < cb && src.charAt(i) != '"') i++;
                if (i >= cb) break;
                i++;
                StringBuilder sb = new StringBuilder();
                while (i < cb) {
                    char c = src.charAt(i);
                    if (c == '\\' && i + 1 < cb) { sb.append(src.charAt(i + 1)); i += 2; continue; }
                    if (c == '"') break;
                    sb.append(c); i++;
                }
                if (sb.length() > 0) res.add(sb.toString());
                i++;
            }
            return res;
        }

        List<Map<String, String>> objArr(String key) {
            List<Map<String, String>> res = new ArrayList<Map<String, String>>();
            int ki = keyPos(key);
            if (ki < 0) return res;
            int ab = src.indexOf('[', ki + key.length() + 2);
            if (ab < 0 || ab > to) return res;
            int ae = closeOf(src, ab, '[', ']');
            if (ae < 0) return res;
            int i = ab + 1;
            while (i < ae) {
                while (i < ae && src.charAt(i) != '{') i++;
                if (i >= ae) break;
                int end = closeOf(src, i, '{', '}');
                if (end < 0) break;
                JsonDoc inner = new JsonDoc(src, i, end);
                Map<String, String> map = new LinkedHashMap<String, String>();
                int j = i + 1;
                while (j < end) {
                    while (j < end && src.charAt(j) != '"') j++;
                    if (j >= end) break;
                    j++;
                    StringBuilder kb = new StringBuilder();
                    while (j < end && src.charAt(j) != '"') { kb.append(src.charAt(j)); j++; }
                    j++;
                    String k = kb.toString();
                    if (!k.isEmpty()) map.put(k, inner.str(k, ""));
                    int ci2 = src.indexOf(':', j);
                    if (ci2 < 0 || ci2 > end) break;
                    int vi = ci2 + 1;
                    while (vi < end && Character.isWhitespace(src.charAt(vi))) vi++;
                    if (vi < end && src.charAt(vi) == '"') {
                        vi++;
                        while (vi < end && src.charAt(vi) != '"') { if (src.charAt(vi) == '\\') vi++; vi++; }
                        j = vi + 1;
                    } else {
                        while (j < end && src.charAt(j) != ',' && src.charAt(j) != '}') j++;
                    }
                }
                if (!map.isEmpty()) res.add(map);
                i = end + 1;
            }
            return res;
        }

        int keyPos(String key) {
            String q = "\"" + key + "\"";
            int i = from;
            while (i < to) {
                int idx = src.indexOf(q, i);
                if (idx < 0 || idx > to) return -1;
                if (idx > from && src.charAt(idx - 1) == '\\') { i = idx + 1; continue; }
                return idx;
            }
            return -1;
        }

        int nextNonWs(int pos) {
            while (pos < to && Character.isWhitespace(src.charAt(pos))) pos++;
            return pos >= to ? -1 : pos;
        }

        static int closeOf(String s, int open, char o, char c) {
            int     depth = 0;
            boolean inStr = false;
            for (int i = open; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (inStr) { if (ch == '\\') { i++; continue; } if (ch == '"') inStr = false; continue; }
                if (ch == '"') { inStr = true; continue; }
                if (ch == o) depth++;
                else if (ch == c) { depth--; if (depth == 0) return i; }
            }
            return -1;
        }

        JsonDoc empty() { return new JsonDoc(src, 0, 0); }
    }

    static void clearCache() throws Exception { deleteDir(NCACHE); log(GREEN, "Cache cleared: " + NCACHE); }
    static void clean()      throws Exception { deleteDir(BUILD);  log(GREEN, "Cleaned build/"); }

    static void deleteDir(Path dir) throws Exception {
        if (!Files.exists(dir)) return;
        Files.walk(dir).sorted(Comparator.reverseOrder())
                .forEach(new java.util.function.Consumer<Path>() {
                    public void accept(Path p) { try { Files.delete(p); } catch (Exception ignored) {} }
                });
    }

    static void startWatch() throws Exception {
        log(CYAN, "Watching src/ for changes...  (Ctrl+C to stop)");
        WatchService watcher = FileSystems.getDefault().newWatchService();
        registerAll(SRC, watcher);
        final ScheduledExecutorService debouncer    = Executors.newSingleThreadScheduledExecutor();
        final ScheduledFuture<?>[]     scheduled    = { null };
        while (true) {
            WatchKey key = watcher.take();
            Path watchedDir = (Path) key.watchable();
            boolean relevant = false;
            for (WatchEvent<?> event : key.pollEvents()) {
                Path changed = watchedDir.resolve((Path) event.context());
                if (isInsideBuild(changed)) continue;
                if (event.kind() == StandardWatchEventKinds.ENTRY_CREATE && Files.isDirectory(changed)) {
                    try { registerAll(changed, watcher); } catch (Exception ignored) {}
                }
                String fname = changed.toString();
                if (fname.endsWith(".java") || fname.endsWith(".kt") || fname.endsWith(".yml")) relevant = true;
            }
            key.reset();
            if (!relevant) continue;
            if (scheduled[0] != null && !scheduled[0].isDone()) scheduled[0].cancel(false);
            scheduled[0] = debouncer.schedule(new Runnable() {
                public void run() {
                    log(YELLOW, "Change detected -- rebuilding...");
                    try { runBuild(false); } catch (Exception e) { log(RED, "Error: " + e.getMessage()); }
                }
            }, DEBOUNCE_MS, TimeUnit.MILLISECONDS);
        }
    }

    static void registerAll(Path root, WatchService watcher) throws Exception {
        if (!Files.exists(root)) return;
        Files.walk(root).filter(new java.util.function.Predicate<Path>() {
            public boolean test(Path p) { return Files.isDirectory(p); }
        }).forEach(new java.util.function.Consumer<Path>() {
            public void accept(Path dir) {
                try {
                    dir.register(watcher,
                            StandardWatchEventKinds.ENTRY_CREATE,
                            StandardWatchEventKinds.ENTRY_MODIFY,
                            StandardWatchEventKinds.ENTRY_DELETE);
                } catch (Exception ignored) {}
            }
        });
    }

    static String buildConfigJson(String n, String v, String m, String a,
            String l, String mc, String api, String srv, boolean sh, String t, String deps) {
        String depsArr;
        if (deps == null || deps.trim().isEmpty()) {
            depsArr = "[]";
        } else {
            StringBuilder sb = new StringBuilder("[");
            String[] parts = deps.split(",");
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append("\"").append(resolveDependencyShorthand(parts[i].trim())).append("\"");
            }
            sb.append("]");
            depsArr = sb.toString();
        }
        return "{\n" +
            "  \"plugin\": {\n" +
            "    \"name\": \""              + n   + "\",\n" +
            "    \"version\": \""           + v   + "\",\n" +
            "    \"main\": \""              + m   + "\",\n" +
            "    \"description\": \"\",\n" +
            "    \"author\": \""            + a   + "\",\n" +
            "    \"website\": \"\",\n" +
            "    \"api-version\": \""       + api + "\",\n" +
            "    \"mc-version\": \""        + mc  + "\",\n" +
            "    \"prefix\": \"\",\n" +
            "    \"load\": \"POSTWORLD\",\n" +
            "    \"default-permission\": \"op\"\n" +
            "  },\n" +
            "  \"build\": {\n" +
            "    \"server\": \""      + srv + "\",\n" +
            "    \"shadow\": "        + sh  + ",\n" +
            "    \"language\": \""    + l   + "\",\n" +
            "    \"java-version\": \"" + javaVer + "\",\n" +
            "    \"generate-example\": true,\n" +
            "    \"watch\": false,\n" +
            "    \"type\": \""        + t   + "\"\n" +
            "  },\n" +
            "  \"server\": {\n" +
            "    \"server-jar\": \"paper.jar\",\n" +
            "    \"server-memory\": \"2G\"\n" +
            "  },\n" +
            "  \"rcon\": {\n" +
            "    \"rcon-host\": \"localhost\",\n" +
            "    \"rcon-port\": \"25575\",\n" +
            "    \"rcon-password\": \"\"\n" +
            "  },\n" +
            "  \"dependencies\": " + depsArr + ",\n" +
            "  \"commands\": [],\n" +
            "  \"permissions\": [],\n" +
            "  \"depend\": [],\n" +
            "  \"softdepend\": [],\n" +
            "  \"loadbefore\": []\n" +
            "}\n";
    }

    static String defaultVersionsTxt() {
        return "1.21.4=1.21\n1.21.3=1.21\n1.21.1=1.21\n1.21=1.21\n" +
               "1.20.6=1.20\n1.20.4=1.20\n1.20.2=1.20\n1.20.1=1.20\n1.20=1.20\n" +
               "1.19.4=1.19\n1.19.2=1.19\n1.19=1.19\n" +
               "1.18.2=1.18\n1.18=1.18\n1.17.1=1.17\n1.17=1.17\n" +
               "1.16.5=1.16\n1.16=1.16\n1.15.2=1.15\n1.15=1.15\n" +
               "1.14.4=1.14\n1.14=1.14\n1.13.2=1.13\n1.13=1.13\n" +
               "1.12.2=1.12\n1.12=1.12\n";
    }

    static void printVersionList() {
        section("Versions");
        int i = 1;
        for (Map.Entry<String, String> e : VERSIONS.entrySet())
            System.out.printf("  (%2d)  %-10s  api: %s%n", i++, e.getKey(), e.getValue());
        System.out.println();
    }

    static void progress(String label, int step, int total) {
        int width  = 20;
        int filled = (int) Math.round((double) step / total * width);
        StringBuilder bar = new StringBuilder();
        for (int i = 0; i < filled; i++)       bar.append("#");
        for (int i = filled; i < width; i++)   bar.append("-");
        System.out.print("\r  " + CYAN + label + RESET + " [" + bar.toString() + "] " + step + "/" + total + "  ");
        if (step == total) System.out.println();
        System.out.flush();
    }

    static void printBanner() {
        System.out.println(PURPLE + BOLD + "\n  nayoi  -  no gradle. no pain. just build.\n" + RESET);
    }

    static void printSummary() {
        System.out.println(CYAN
            + "\n  +--------------------------------+"
            + "\n  |  " + pad(name + " v" + version, 30) + "|"
            + "\n  |  MC " + pad(mcVer + "  API " + apiVer, 27) + "|"
            + "\n  |  " + pad(server + (shadow ? "  shadow-jar" : "  standard-jar"), 30) + "|"
            + "\n  |  " + pad(lang + "  java" + javaVer, 30) + "|"
            + "\n  +--------------------------------+" + RESET + "\n");
    }

    static void printHelp() {
        System.out.println(BOLD + "  Usage:" + RESET);
        System.out.println(GREEN + "  java nayoi.java" + RESET + "                   build the plugin");
        System.out.println(GREEN + "  java nayoi.java --full" + RESET + "            force full recompile");
        System.out.println(GREEN + "  java nayoi.java --watch" + RESET + "           build + watch for changes");
        System.out.println(GREEN + "  java nayoi.java --dev" + RESET + "             build + server + watch + auto-reload");
        System.out.println(GREEN + "  java nayoi.java --reload" + RESET + "          build, copy jar, RCON reload");
        System.out.println(GREEN + "  java nayoi.java --run" + RESET + "             start the server");
        System.out.println(GREEN + "  java nayoi.java --init" + RESET + "            create a new plugin project");
        System.out.println(GREEN + "  java nayoi.java --init-mod" + RESET + "        create a new Fabric mod scaffold");
        System.out.println(GREEN + "  java nayoi.java new <name>" + RESET + "        quick project without prompts");
        System.out.println(GREEN + "  java nayoi.java add <dep>" + RESET + "         add a Maven dependency");
        System.out.println(GREEN + "  java nayoi.java --versions" + RESET + "        list supported MC versions");
        System.out.println(GREEN + "  java nayoi.java --clean" + RESET + "           delete build/");
        System.out.println(GREEN + "  java nayoi.java --cache-clear" + RESET + "     delete ~/.nayoi/cache");
        System.out.println();
        System.out.println(BOLD + "  Quick shorthands for  nayoi add:" + RESET);
        System.out.println(DIM + "  gson, guava, commons-lang, hikari, mysql, sqlite," + RESET);
        System.out.println(DIM + "  postgresql, mongodb, jackson, jedis, adventure, commodore" + RESET);
        System.out.println();
    }

    static String readFile(Path p) throws Exception {
        byte[] bytes = Files.readAllBytes(p);
        return new String(bytes, "UTF-8");
    }

    static void writeFile(Path p, String content) throws Exception {
        Files.write(p, content.getBytes("UTF-8"));
    }

    static void section(String t) { System.out.println(BLUE + BOLD + "\n  --- " + t + " " + RESET); }
    static void log(String col, String msg) { System.out.println(col + "  " + msg + RESET); }
    static String pad(String s, int len) {
        if (s.length() >= len) return s.substring(0, len);
        StringBuilder sb = new StringBuilder(s);
        for (int i = s.length(); i < len; i++) sb.append(' ');
        return sb.toString();
    }
    static String slug(String s) { return s.toLowerCase().replaceAll("[^a-z0-9]+", "-"); }
    static String promptUntilValid(Scanner sc, String q, String def, String[] msgs, String[] patterns) {
        while (true) {
            String val = prompt(sc, q, def);
            boolean ok = true;
            for (int i = 0; i < patterns.length; i++) {
                if (!val.matches(patterns[i])) {
                    log(RED, "Invalid: " + msgs[i]);
                    ok = false;
                    break;
                }
            }
            if (ok) return val;
        }
    }

    static String prompt(Scanner sc, String q, String def) {
        String hint = def.isEmpty() ? "" : " [" + def + "]";
        System.out.print(YELLOW + "  ? " + q + hint + ": " + RESET);
        System.out.flush();
        String in = sc.nextLine().trim();
        return in.isEmpty() ? def : in;
    }
}
