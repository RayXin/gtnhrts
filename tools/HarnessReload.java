import java.io.IOException;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.Instrumentation;
import java.net.JarURLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.jar.JarFile;

/** 仅随本机测试端显式启动。只替换已加载的开发模组方法，不在游戏 API 暴露类加载。 */
public final class HarnessReload {
    private static final Path DIR=Path.of("harness-dev");
    private static final Path REQUEST=DIR.resolve("update.jar");
    private static final Path REPORT=DIR.resolve("result.txt");

    public static void premain(String args,Instrumentation jvm) throws IOException {
        Path trigger=Path.of("gtnhrts-e2e.trigger");
        if (!Files.isRegularFile(trigger) || !Files.readString(trigger).trim().matches("loopback:[0-9]+")) return;
        if (!jvm.isRedefineClassesSupported()) throw new UnsupportedOperationException("需要支持 HotSwap 的 JDK");
        Path original;
        try (var files=Files.newDirectoryStream(Path.of("mods"),"gtnhrts-*-harness-dev.jar")) {
            var choices=files.iterator();
            if (!choices.hasNext()) return;
            original=choices.next().toRealPath();
            if (choices.hasNext()) return;
        }
        Files.createDirectories(DIR);
        Files.deleteIfExists(REQUEST);
        Map<String,Long> data;
        try (var jar=new JarFile(original.toFile())) {
            data=contents(jar);
        }
        REPORT.toFile().deleteOnExit();
        Files.writeString(REPORT,"READY "+ProcessHandle.current().pid());
        var watcher=new Thread(() -> watch(jvm,original,data),"GTNH RTS development reload");
        watcher.setDaemon(true);
        watcher.start();
    }

    // 只常驻 ZIP 索引。读取更新时只解压有变化的类。
    private static Map<String,Long> contents(JarFile jar) {
        var data=new HashMap<String,Long>();
        for (var entries=jar.entries();entries.hasMoreElements();) {
            var entry=entries.nextElement();
            var name=entry.getName();
            if (entry.isDirectory() || name.equalsIgnoreCase("META-INF/MANIFEST.MF")) continue;
            data.put(name,(entry.getSize()<<32)|entry.getCrc());
        }
        return data;
    }

    private static void watch(Instrumentation jvm,Path original,Map<String,Long> previous) {
        try {
            while (true) {
                Thread.sleep(500);
                if (!Files.isRegularFile(REQUEST)) continue;
                String result;
                try (var jar=new JarFile(REQUEST.toFile())) {
                    var update=contents(jar);
                    int changed=replace(jvm,original,jar,previous,update);
                    previous=update;
                    result="APPLIED "+changed;
                } catch (Exception | LinkageError error) {
                    result="RESTART "+error;
                }
                Files.delete(REQUEST);
                Files.writeString(REPORT,result);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (IOException failure) {
            System.err.println("Harness reload: "+failure);
        }
    }

    private static int replace(Instrumentation jvm,Path original,JarFile jarFile,Map<String,Long> previous,Map<String,Long> update)
            throws Exception {
        if (!previous.keySet().equals(update.keySet())) throw new IllegalArgumentException("类或资源清单变化");
        var loaded=new HashMap<String,Class<?>>();
        for (var type:jvm.getAllLoadedClasses()) {
            if (type.getName().startsWith("com.gtnhrts.")) loaded.put(type.getName().replace('.','/')+".class",type);
        }
        var changes=new ArrayList<ClassDefinition>();
        for (var entry:update.entrySet()) {
            String path=entry.getKey();
            if (entry.getValue().equals(previous.get(path))) continue;
            var type=loaded.get(path);
            if (type==null || !jvm.isModifiableClass(type) || path.toLowerCase(Locale.ROOT).contains("/mixin"))
                throw new IllegalArgumentException("资源、启动补丁或未加载的类 "+path);
            var url=type.getClassLoader().getResource(path);
            if (url==null || !(url.openConnection() instanceof JarURLConnection jar)
                    || !Files.isSameFile(original,Path.of(jar.getJarFileURL().toURI())))
                throw new IllegalArgumentException("非当前开发模组 "+path);
            try (var stream=jarFile.getInputStream(jarFile.getJarEntry(path))) {
                changes.add(new ClassDefinition(type,stream.readAllBytes()));
            }
        }
        // JVM 一次提交整组。任一类结构不兼容时，全部保留原实现。
        if (!changes.isEmpty()) jvm.redefineClasses(changes.toArray(ClassDefinition[]::new));
        return changes.size();
    }
}
