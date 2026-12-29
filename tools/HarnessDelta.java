import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.jar.JarFile;
import java.util.spi.ToolProvider;

/** 外部开发工具。只增加源码行时，未加载的内部类仍能沿用原 JAR 中的字节码。 */
final class HarnessDelta {
    private static final ToolProvider JAVAP=ToolProvider.findFirst("javap").orElseThrow();

    private static String listing(Path jar,String name) {
        var text=new StringWriter();
        var out=new PrintWriter(text);
        String type=name.substring(0,name.length()-6).replace('/','.');
        if (JAVAP.run(out,out,"-p","-v","-classpath",jar.toString(),type)!=0)
            throw new IllegalArgumentException("无法比较 "+name);
        // 保留常量池、所有成员、注解、属性、指令和行号对应的指令位置。
        return text.toString().replaceFirst("(?s)\\A[^\\n]*\\n[^\\n]*\\n[^\\n]*\\n","")
                .replaceAll("(?m)^( +line )\\d+(: \\d+)$","$1#$2");
    }

    public static void main(String[] args) throws Exception {
        Path original=Path.of(args[0]), candidate=Path.of(args[1]), staged=Path.of(args[2]);
        Files.copy(candidate,staged,StandardCopyOption.REPLACE_EXISTING);
        try (var old=new JarFile(original.toFile()); var build=new JarFile(candidate.toFile());
             var target=FileSystems.newFileSystem(staged,Map.of())) {
            for (var it=build.entries();it.hasMoreElements();) {
                var entry=it.nextElement();
                String name=entry.getName();
                var prior=old.getJarEntry(name);
                if (prior==null || !name.endsWith(".class") || prior.getCrc()==entry.getCrc()) continue;
                if (listing(original,name).equals(listing(candidate,name))) {
                    try (var input=old.getInputStream(prior)) {
                        Files.copy(input,target.getPath(name),StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
    }
}
