/**
 * $RCSfile: CompileJava.java,v $
 * $Revision: 1.0 $
 * $Date: 2025/08/25 $
 * <p>
 * Copyright (c) 2025 ooder.net
 * </p>
 * <p>
 * Company: ooder.net
 * </p>
 * <p>
 * License: MIT License
 * </p>
 */
package net.ooder.common.util;

import javassist.ByteArrayClassPath;
import javassist.ClassPool;
import net.ooder.common.logging.ChromeProxy;
import net.ooder.common.util.java.DynamicClassLoader;
import net.ooder.common.util.java.TmpJavaFileManager;
import net.ooder.common.util.java.TmpJavaFileObject;
import net.ooder.config.JDSConfig;
import net.ooder.config.JDSUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.tools.*;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

public class CompileJava {

    private static final Logger log = LoggerFactory.getLogger(CompileJava.class);

    /**
     * 嵌套 jar 抽取缓存（key=外层jar路径!嵌套条目@修改时间）
     */
    private static final Map<String, String> NESTED_JAR_EXTRACT_CACHE = new ConcurrentHashMap<>();

    /**
     * 嵌套 jar 抽取目录的显式覆盖开关（绝对路径）。
     */
    private static final String COMPILE_CP_DIR_PROP = "ooder.compile.classpath.dir";

    /**
     * 旧落点（相对 JDS 运行根）。★ 2026-10-17（D0-b）：**不再写入**，仅用于日志提示。
     *
     * <p>原因：{@code JDSServer.loadLibs(Config.applicationHome())} 是**递归**扫描 CWD 的
     * （`JDSServer.java:1309-1326`），而 codeAgent 每次编译都会重建该目录（约 256 个第三方 jar）；
     * 下次启动时这些 jar 会被逐个 defineClass，实测直接导致启动卡死（CPU 99%、每 1.6s 重试）。</p>
     */
    private static final String COMPILE_CP_LEGACY_REL_DIR = "data" + File.separator + ".compile-classpath";

    private static volatile boolean compileCpDirLogged = false;

    /**
     * 胖 jar BOOT-INF/lib 全量抽取结果缓存（进程内）
     */
    private static volatile String fatJarNestedLibs = null;



    public static boolean isDebug() {
        boolean debug = false;
        try {
            String path = JDSUtil.getJdsRealPath();
            if (path != null && path.indexOf("target") > -1) {
                debug = true;
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
        return debug;

    }

    public static String getDebugLibPath() throws IOException {
        String libPath = JDSUtil.getJdsRealPath() + File.separator + "lib";
        return libPath;
    }

    public static String getDebugClassPath() throws IOException {
        String classPath = JDSUtil.getJdsRealPath() + File.separator + "classes";
        return classPath;
    }

    public static boolean compile(Set<File> list, Set<String> libPaths, Set<String> classPaths, ChromeProxy log) throws IOException {
        boolean compile = true;
        Set<File> compList = new HashSet<>();
        String libPath = JDSUtil.getJdsRealPath() + File.separator + "lib";
        String dest = JDSUtil.getJdsRealPath() + File.separator + "classes";
        if (libPaths == null) {
            libPaths = new HashSet<>();
        }
        for (File javaFile : list) {
            if (javaFile.exists()) {
                String javaFilePath = javaFile.getAbsolutePath();
                javaFilePath = javaFilePath.substring(0, javaFilePath.length() - ".java".length());
                File classFile = new File(javaFilePath + ".class");
                if (!classFile.exists()) {
                    compList.add(javaFile);
                } else if (javaFile.exists() && (javaFile.lastModified() - classFile.lastModified() > 1000)) {
                    compList.add(javaFile);
                    classFile.delete();
                }
            }
        }
        if (compList.size() > 0) {
            libPaths.add(new File(libPath).getAbsolutePath());
            libPaths.add(new File(dest).getAbsolutePath());
            compile = compile(compList, dest, libPaths, classPaths, log);
        }
        return compile;
    }


    public static boolean compile(File file, Set<String> classPaths, ChromeProxy log) throws IOException {
        Set<File> list = new LinkedHashSet<>();
        list.add(file);
        return compile(list, null, classPaths, log);
    }


    public static boolean compile(File file, Set<String> libPaths, Set<String> classPaths, ChromeProxy log) throws IOException {
        Set<File> list = new LinkedHashSet<>();
        list.add(file);
        return compile(list, libPaths, classPaths, log);
    }

    private static String getSeparator() {
        String osName = System.getProperty("os.name").toLowerCase();
        String separator;
        if ("linux".equals(osName)) {
            separator = ":";
        } else {
            separator = ";";
        }
        return separator;
    }


    private static boolean compile(Set<File> javaFiles, String des, Set<String> libPaths, Set<String> classSrcPaths, ChromeProxy log) throws IOException {
        String classpath = getLibPathFromDirs(libPaths);
        // ★ 2026-10-16（报销审计 §3.23.5 实验修复）：**多文件 javac 同样需要平台基础包类路径**。
        //   现象（jzss 8098 实测）：D2CCompiler 的 PRE_COMPILE 走本重载（整源码根编译），
        //   类路径里只有 JDSHome lib/classes + 工程 lib，缺 net.ooder.annotation / engine.ub.* /
        //   jds.core.esb 等平台包 ⇒ 整根编译必然报“程序包不存在”（`编译 出错ExpenseClaimAPIImpl`）。
        //   而单类 `dynCompile(...)` 早已拼入 `getThreadClassLoaderClasspath()`（含抽取的 BOOT-INF/lib），
        //   故两者口径不一致是本次缺陷根因。此处对齐口径；异常时静默降级（不影响原有行为）。
        //   关闭开关：-Dooder.compile.multifile.platform-cp=false
        if (!"false".equalsIgnoreCase(System.getProperty("ooder.compile.multifile.platform-cp", "true"))) {
            try {
                String platformCp = getThreadClassLoaderClasspath();
                if (platformCp != null && !platformCp.isEmpty()) {
                    classpath = (classpath == null || classpath.isEmpty())
                            ? platformCp
                            : platformCp + getSeparator() + classpath;
                }
            } catch (Throwable t) {
                CompileJava.log.warn("[CompileJava] 追加平台类路径失败(忽略，按原口径继续): {}", t.getMessage());
            }
        }
        Long start = System.currentTimeMillis();
        log.printLog("start JavaCompiler " + classSrcPaths.toString(), false);
        log.printLog("开始编译，共计" + javaFiles.size() + "个", true);
        JavaCompiler javaCompiler = ToolProvider.getSystemJavaCompiler();
        if (javaCompiler == null) {
            log.printError("没有编译器不能编译");
            throw new RuntimeException("没有编译器不能编译");
        }
        File dir = new File(des);
        if (!dir.exists()) {
            dir.mkdirs();
        }


        List<String> optionList = new ArrayList();
        optionList.add("-d");
        optionList.add(dir.getCanonicalPath());
        optionList.add("-parameters");
        optionList.add("-encoding");
        optionList.add("UTF-8");
        // optionList.add("-verbose");


        if (classpath != null) {
            optionList.add("-classpath");
            classpath = ".;" + JDSConfig.getAbsolutePath("") + getSeparator() + classpath + dir.getCanonicalPath() + File.separator;
            for (String classSrcPath : classSrcPaths) {
                File file = new File(classSrcPath);
                if (file.exists()) {
                    classpath = classpath + getSeparator() + file.getCanonicalPath() + File.separator;
                }
            }
            optionList.add(classpath);
        }
        List<TmpJavaFileObject> files = new ArrayList<>();
        for (File javaFile : javaFiles) {
            if (javaFile.exists()) {
                String fileName = javaFile.getName();
                fileName = fileName.substring(0, fileName.length() - ".java".length());
                FileInputStream inputStream = new FileInputStream(javaFile);
                // ★ 修复\u2103编码错误：指定UTF-8读取Java源文件
                String javaCode = IOUtility.toString(inputStream, "UTF-8");
                IOUtility.shutdownStream(inputStream);
                TmpJavaFileObject fileObject = new TmpJavaFileObject(fileName, javaCode);
                files.add(fileObject);
            }

        }
        // log.printLog("start JavaCompiler optionList=" + optionList, false);
        log.printLog("start JavaCompiler " + classSrcPaths.toString(), false);
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<JavaFileObject>();
        TmpJavaFileManager javaFileManager =
                new TmpJavaFileManager(javaCompiler.getStandardFileManager(diagnostics, null, null));

        if (!javaCompiler.getTask(null, javaFileManager, diagnostics, optionList, null, files).call()) {
            StringBuilder errorMsg = new StringBuilder();
            for (Diagnostic d : diagnostics.getDiagnostics()) {
                JavaFileObject fileObject = (JavaFileObject) d.getSource();
                String err = String.format("Compilation error: Line %d - %s%n", d.getLineNumber(),
                        d.getMessage(null));
                if (fileObject != null) {
                    String fileName = fileObject.getName();
                    String fileNameBuff = "编译 出错" + fileName;
                    err = fileNameBuff + System.lineSeparator() + err;
                }
                errorMsg.append(err);
                System.err.print(err);
            }
            javaFileManager.close();
            javaFileManager.flush();
            throw new IOException(errorMsg.toString());
        }
        List<Class> classes = new ArrayList<>();
        Map<String, JavaFileObject> fileObjectMap = javaFileManager.getFileObjectMap();
        ClassUtility.getFileObjectMap().putAll(fileObjectMap);
        for (Map.Entry<String, JavaFileObject> entry : fileObjectMap.entrySet()) {
            String className = entry.getKey();
            TmpJavaFileObject bytesJavaFileObject = (TmpJavaFileObject) entry.getValue();
            DynamicClassLoader loader = ClassUtility.getDynamicClassLoader(className, bytesJavaFileObject, false);
            Class clazz = null;
            try {
                clazz = loader.findClass(className);
            } catch (ClassNotFoundException e) {
                loader = ClassUtility.getDynamicClassLoader(className, bytesJavaFileObject, true);
                try {
                    clazz = loader.findClass(entry.getKey());
                } catch (ClassNotFoundException e1) {
                    e1.printStackTrace();
                }
            }
            if (clazz != null) {
                classes.add(clazz);
                ClassUtility.dynClassMap.put(className, clazz);
                ClassPool pool = ClassPool.getDefault();
                ByteArrayClassPath path = new ByteArrayClassPath(className, bytesJavaFileObject.getCompiledBytes());
                pool.appendClassPath(path);
            }
        }
        log.printLog("end JavaCompiler " + classSrcPaths.toString(), false);
        javaFileManager.close();
        javaFileManager.flush();

        return true;
    }


    public static boolean compile(String src, Set<String> paths, ChromeProxy chrome) throws IOException {
        File srcFile = new File(src);
        Set<File> list = new LinkedHashSet<File>();
        getAllJavaFile(srcFile, list);
        return compile(list, null, paths, chrome);
    }


    public static synchronized Class dynCompile(String className, String classCode, String classPath) throws IOException, ClassNotFoundException {
        Class clazz = null;

        JavaCompiler javaCompiler = ToolProvider.getSystemJavaCompiler();
        List<JavaFileObject> fileObjects = new ArrayList<JavaFileObject>();
        String simpleName = className;
        if (simpleName.indexOf(".") > -1) {
            simpleName = simpleName.substring(simpleName.lastIndexOf(".") + 1);
        }
        TmpJavaFileObject sourceJavaFileObject = new TmpJavaFileObject(simpleName, classCode);
        fileObjects.add(sourceJavaFileObject);
        String libPath = JDSUtil.getJdsRealPath() + File.separator + "lib";
        String dest = JDSUtil.getJdsRealPath() + File.separator + "classes";

        Set<String> paths = new HashSet<>();
        paths.add(libPath);
        paths.add(dest);
        String classpath = getLibPathFromDirs(paths);

        String threadClasspath = getThreadClassLoaderClasspath();
        if (threadClasspath != null && !threadClasspath.isEmpty()) {
            classpath = threadClasspath + getSeparator() + classpath;
        }

        List<String> optionList = new ArrayList();
        File dir = new File(classPath);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        optionList.add("-d");
        optionList.add(dir.getCanonicalPath());
        optionList.add("-parameters");
        optionList.add("-encoding");
        optionList.add("UTF-8");
        optionList.add("-classpath");
        classpath = "." + getSeparator() + JDSConfig.getAbsolutePath("") + getSeparator() + classpath + dir.getCanonicalPath() + "/" + getSeparator() + classPath;
        optionList.add(classpath);
        DiagnosticCollector<JavaFileObject> collector = new DiagnosticCollector<>();

        TmpJavaFileManager javaFileManager =
                new TmpJavaFileManager(javaCompiler.getStandardFileManager(collector, null, null));

        if (!javaCompiler.getTask(null, javaFileManager, collector, optionList, null, fileObjects).call()) {
            StringBuilder errorMsg = new StringBuilder();
            for (Diagnostic d : collector.getDiagnostics()) {
                String err = String.format("Compilation error: Line %d - %s%n", d.getLineNumber(),
                        d.getMessage(null));
                errorMsg.append(err);
                System.err.print(err);
            }
            javaFileManager.close();
            javaFileManager.flush();
            throw new IOException(errorMsg.toString());
        }

        Map<String, JavaFileObject> fileObjectMap = javaFileManager.getFileObjectMap();
        ClassUtility.getFileObjectMap().putAll(fileObjectMap);
        for (Map.Entry<String, JavaFileObject> entry : fileObjectMap.entrySet()) {
            String actualClassName = entry.getKey();
            TmpJavaFileObject bytesJavaFileObject = (TmpJavaFileObject) entry.getValue();
            String fileName = actualClassName.replace(".", "/") + ".class";
            File classFile = new File(classPath, fileName);
            DynamicClassLoader loader = new DynamicClassLoader(bytesJavaFileObject, actualClassName);
            Class loadedClazz = null;
            try {
                loadedClazz = loader.findClass(actualClassName);
            } catch (Exception e) {
                // findClass failed, skip
            }
            if (loadedClazz != null) {
                ClassUtility.getDynClassMap().put(actualClassName, loadedClazz);
                loader.dumpFile(classFile);
                ClassPool pool = ClassPool.getDefault();
                ByteArrayClassPath path = new ByteArrayClassPath(actualClassName, bytesJavaFileObject.getCompiledBytes());
                pool.appendClassPath(path);
                if (actualClassName.equals(className)) {
                    clazz = loadedClazz;
                }
            } else if (actualClassName.equals(className)) {
                // findClass failed for target class
            }
        }

        return clazz;

    }


    public static boolean compile(String src, Set<String> paths, Set<String> classPaths, ChromeProxy chrome) throws IOException {
        File srcFile = new File(src);
        Set<File> list = new LinkedHashSet<>();
        getAllJavaFile(srcFile, list);
        return compile(list, paths, classPaths, chrome);
    }

    public static Set<File> getAllJavaFile(File srcFile) {
        return getAllJavaFile(srcFile, null);
    }

    private static Set<File> getAllJavaFile(File srcFile, Set<File> list) {
        if (list == null) {
            list = new LinkedHashSet<>();
        }
        if (srcFile.isDirectory()) {
            File[] fs = srcFile.listFiles();
            for (int i = 0; i < fs.length; i++) {
                getAllJavaFile(fs[i], list);
            }
        } else {
            if (srcFile.getName().endsWith(".java")) {
                list.add(srcFile);
            }

        }
        return list;
    }

    private static void getLibPathFromDir(File dir, StringBuilder sb) throws IOException {
        if (dir.isDirectory()) {
            File[] fs = dir.listFiles();
            for (int i = 0; i < fs.length; i++) {
                getLibPathFromDir(fs[i], sb);
            }
        } else {
            if (dir.getName().endsWith(".jar")) {
                sb.append(dir.getCanonicalPath());
                sb.append(getSeparator());
            }
        }
    }


    private static String getThreadClassLoaderClasspath() {
        try {
            StringBuilder cp = new StringBuilder();
            ClassLoader cl = Thread.currentThread().getContextClassLoader();
            if (cl instanceof java.net.URLClassLoader) {
                java.net.URL[] urls = ((java.net.URLClassLoader) cl).getURLs();
                if (urls != null && urls.length > 0) {
                    for (java.net.URL url : urls) {
                        String normalized = normalizeClasspathEntry(url.toString());
                        if (normalized != null && !normalized.isEmpty()) {
                            cp.append(normalized).append(getSeparator());
                        }
                    }
                }
            }
            // Spring Boot 胖 jar：classloader URL 多为嵌套 jar（jar:file:xxx!/BOOT-INF/lib/a.jar），
            // javac 无法解析。追加 BOOT-INF/lib 全部依赖 jar 的磁盘抽取路径，保证可编译。
            String nestedLibs = getFatJarNestedLibsClasspath();
            if (!nestedLibs.isEmpty()) {
                cp.append(nestedLibs);
            }
            if (cp.length() > 0) {
                return cp.toString();
            }
            // 兜底：java.class.path + CodeSource 探测（同样做嵌套 jar 规范化）
            String javaClassPath = System.getProperty("java.class.path");
            if (javaClassPath != null && !javaClassPath.isEmpty()) {
                // On Windows, java.class.path uses ";" as separator and paths contain ":" (e.g. "E:\...").
                // On Linux, it uses ":" as separator and paths don't contain ":".
                // We must only split on the OS-specific separator, NOT blindly replace all colons/semicolons.
                String osSeparator = getSeparator();
                String result;
                if (";".equals(osSeparator)) {
                    // Windows: separator is ";", paths contain ":" — just use javaClassPath as-is
                    result = javaClassPath;
                } else {
                    // Linux: separator is ":", paths don't contain ":" — replace ";" to ":" if any
                    result = javaClassPath.replace(";", ":");
                }
                // JDK 9+: java.class.path may not contain all runtime dependencies.
                // Supplement with JARs discoverable via known classes' CodeSource locations.
                String supplementalClasspath = discoverClasspathFromCodeSource();
                if (supplementalClasspath != null && !supplementalClasspath.isEmpty()) {
                    result = result + osSeparator + supplementalClasspath;
                }
                return result;
            }
        } catch (Exception e) {
            log.error("[CompileJava] getThreadClassLoaderClasspath failed: {}", e.getMessage());
        }
        return null;
    }

    /**
     * Discover classpath entries from known classes' CodeSource locations.
     * This supplements java.class.path which may be incomplete in JDK 9+ module mode.
     */
    private static String discoverClasspathFromCodeSource() {
        StringBuilder sb = new StringBuilder();
        Set<String> added = new HashSet<>();
        // Probe known framework classes to find their JAR locations (using reflection to avoid compile-time dependency)
        String[] probeClassNames = {
                "net.ooder.annotation.AggregationType",
                "net.ooder.common.util.ClassUtility",
                "net.ooder.engine.codegen.java.AggRootBuild",
                "net.ooder.jds.core.esb.EsbBeanFactory",
                "net.ooder.jds.core.esb.EsbUtil",
                "net.ooder.common.database.ConnectionManagerFactory",
                "net.ooder.config.JDSConfig"
        };
        try {
            String existingClasspath = System.getProperty("java.class.path");
            for (String className : probeClassNames) {
                try {
                    Class<?> clazz = Class.forName(className);
                    java.security.CodeSource cs = clazz.getProtectionDomain().getCodeSource();
                    if (cs != null && cs.getLocation() != null) {
                        // 胖 jar 下 CodeSource 为嵌套 jar URL，需抽取为磁盘文件后才能被 javac 使用
                        String path = normalizeClasspathEntry(cs.getLocation().toString());
                        if (path == null || path.isEmpty()) {
                            continue;
                        }
                        // Only add if not already in java.class.path
                        if (!added.contains(path) && (existingClasspath == null || !existingClasspath.contains(path))) {
                            added.add(path);
                            sb.append(path).append(getSeparator());
                        }
                    }
                } catch (ClassNotFoundException ignored) {
                    // Class not available at runtime, skip
                } catch (Exception ignored) {
                }
            }
        } catch (Exception e) {
            log.error("[CompileJava] discoverClasspathFromCodeSource failed: {}", e.getMessage());
        }
        return sb.toString();
    }

    /**
     * 将运行期类路径条目规范化为 javac 可识别的文件路径。
     * <p>Spring Boot 胖 jar 下依赖以嵌套 jar 形式存在（jar:file:xxx!/BOOT-INF/lib/a.jar），
     * javac 无法解析该 URL，此处将嵌套 jar 抽取为磁盘文件并返回其绝对路径。</p>
     */
    private static String normalizeClasspathEntry(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        String p = raw.trim();
        try {
            p = URLDecoder.decode(p, "UTF-8");
        } catch (Exception ignored) {
        }
        // jar:file:/x/StudioNew.jar!/BOOT-INF/lib/a.jar 或 file:/x.jar!/BOOT-INF/lib/a.jar
        int bang = p.indexOf("!/");
        if (bang > 0) {
            String outer = p.substring(0, bang);
            if (outer.startsWith("jar:")) {
                outer = outer.substring(4);
            }
            if (outer.startsWith("file:")) {
                outer = outer.substring(5);
            }
            String inner = p.substring(bang + 2);
            while (inner.startsWith("/")) {
                inner = inner.substring(1);
            }
            return extractNestedJar(outer, inner);
        }
        if (p.startsWith("file:")) {
            p = p.substring(5);
        }
        // Windows 盘符路径 /E:/xxx → E:/xxx（保留原有行为）；Linux 绝对路径保持不变
        if (p.startsWith("/") && p.length() > 2 && Character.isLetter(p.charAt(1)) && p.charAt(2) == ':') {
            p = p.substring(1);
        }
        return p;
    }

    /**
     * 解析嵌套 jar 抽取目录（默认落在 JDS 运行根**之外**）。
     *
     * <p>优先级：`-Dooder.compile.classpath.dir` &gt; `${java.io.tmpdir}/ooder-compile-cp/{实例哈希}`
     * &gt; `${user.home}/.ooder/compile-cp/{实例哈希}`（仅当 tmpdir 落在实例根内时）。</p>
     */
    private static File resolveCompileCpDir() {
        String override = System.getProperty(COMPILE_CP_DIR_PROP);
        if (override != null && !override.trim().isEmpty()) {
            return new File(override.trim());
        }
        try {
            String home = JDSUtil.getJdsRealPath();
            String tag = String.format("%08x", home.hashCode());
            String tmp = System.getProperty("java.io.tmpdir", "/tmp");
            File dir = new File(new File(tmp, "ooder-compile-cp"), tag);
            if (isUnder(dir, home)) {
                dir = new File(new File(System.getProperty("user.home", tmp), ".ooder/compile-cp"), tag);
            }
            if (!compileCpDirLogged) {
                compileCpDirLogged = true;
                log.info("[CompileJava] 嵌套 jar 抽取目录: {}（实例根 {}；旧落点 {}{}{} 已弃用，避免 JDS 递归扫描）",
                        dir.getAbsolutePath(), home, home, File.separator, COMPILE_CP_LEGACY_REL_DIR);
            }
            return dir;
        } catch (Exception e) {
            log.warn("[CompileJava] cannot resolve extract dir: {}", e.getMessage());
            return null;
        }
    }

    private static boolean isUnder(File child, String parent) {
        if (parent == null || parent.isEmpty()) {
            return false;
        }
        String p = parent.endsWith(File.separator) ? parent : parent + File.separator;
        return child.getAbsolutePath().startsWith(p);
    }

    /**
     * 从外层胖 jar 中抽取指定嵌套 jar 到本地磁盘缓存目录，返回抽取后的绝对路径。
     * 抽取结果按 (外层jar路径!嵌套条目@修改时间) 缓存，部署替换 jar 后进程重启自动重新抽取。
     */
    private static String extractNestedJar(String outerJarPath, String innerEntry) {
        File outer = new File(outerJarPath);
        if (!outer.isFile()) {
            log.warn("[CompileJava] nested jar outer not found: {}", outerJarPath);
            return null;
        }
        String key = outerJarPath + "!" + innerEntry + "@" + outer.lastModified();
        String cached = NESTED_JAR_EXTRACT_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        String baseName = innerEntry;
        int slash = baseName.lastIndexOf('/');
        if (slash >= 0) {
            baseName = baseName.substring(slash + 1);
        }
        File extractDir = resolveCompileCpDir();
        if (extractDir == null) {
            return null;
        }
        if (!extractDir.exists() && !extractDir.mkdirs()) {
            log.warn("[CompileJava] cannot create extract dir: {}", extractDir.getAbsolutePath());
            return null;
        }
        File target = new File(extractDir, baseName);
        try (JarFile jf = new JarFile(outer)) {
            JarEntry entry = jf.getJarEntry(innerEntry);
            if (entry == null && !innerEntry.startsWith("BOOT-INF/lib/")) {
                entry = jf.getJarEntry("BOOT-INF/lib/" + innerEntry);
            }
            if (entry == null) {
                log.warn("[CompileJava] nested jar entry not found: {} in {}", innerEntry, outerJarPath);
                return null;
            }
            if (target.exists() && target.length() == entry.getSize()) {
                NESTED_JAR_EXTRACT_CACHE.put(key, target.getAbsolutePath());
                return target.getAbsolutePath();
            }
            try (InputStream is = jf.getInputStream(entry);
                 FileOutputStream fos = new FileOutputStream(target)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) {
                    fos.write(buf, 0, n);
                }
            }
        } catch (IOException e) {
            log.warn("[CompileJava] extract nested jar failed: {} <- {}, err={}", outerJarPath, innerEntry, e.getMessage());
            return null;
        }
        NESTED_JAR_EXTRACT_CACHE.put(key, target.getAbsolutePath());
        log.info("[CompileJava] nested jar extracted for javac: {}", target.getAbsolutePath());
        return target.getAbsolutePath();
    }

    /**
     * Spring Boot 胖 jar 场景：抽取 BOOT-INF/lib 下全部依赖 jar，返回可直接供 javac -classpath 使用的路径串。
     * 结果按进程缓存（jar 替换后进程重启自动重新抽取）。
     */
    private static String getFatJarNestedLibsClasspath() {
        if (fatJarNestedLibs != null) {
            return fatJarNestedLibs;
        }
        String cp = System.getProperty("java.class.path");
        if (cp == null || cp.isEmpty()) {
            return "";
        }
        String firstEntry = cp.split(Pattern.quote(File.pathSeparator))[0];
        File f = new File(firstEntry);
        if (!f.isFile() || !f.getName().endsWith(".jar")) {
            return "";
        }
        String outerAbs = f.getAbsolutePath();
        try (JarFile jf = new JarFile(f)) {
            if (jf.getJarEntry("BOOT-INF/lib/") == null) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            Enumeration<JarEntry> entries = jf.entries();
            while (entries.hasMoreElements()) {
                JarEntry e = entries.nextElement();
                String name = e.getName();
                if (name.startsWith("BOOT-INF/lib/") && name.endsWith(".jar") && !e.isDirectory()) {
                    String extracted = extractNestedJar(outerAbs, name);
                    if (extracted != null) {
                        sb.append(extracted).append(getSeparator());
                    }
                }
            }
            fatJarNestedLibs = sb.toString();
            log.info("[CompileJava] fat jar BOOT-INF/lib nested jars prepared for javac: size={}", fatJarNestedLibs.length());
            return fatJarNestedLibs;
        } catch (IOException e) {
            log.warn("[CompileJava] scan fat jar libs failed: {}", e.getMessage());
            return "";
        }
    }


    private static volatile String cachedClasspath = null;
    private static volatile long classpathCacheTime = 0;
    private static final long CLASSPATH_CACHE_TTL = 60000;

    private static String getLibPathFromDirs(Set<String> dir) throws IOException {
        if (dir == null || dir.isEmpty()) {
            return null;
        }
        if (cachedClasspath != null && System.currentTimeMillis() - classpathCacheTime < CLASSPATH_CACHE_TTL) {
            return cachedClasspath;
        }
        StringBuilder sb = new StringBuilder();
        for (String path : dir) {
            if (path != null) {
                File d = new File(path);
                if (d.isDirectory()) {
                    getLibPathFromDir(d, sb);
                }
            }
        }
        cachedClasspath = sb.toString();
        classpathCacheTime = System.currentTimeMillis();
        return cachedClasspath;
    }


    public static void main(String[] args) throws Exception {


    }

}
