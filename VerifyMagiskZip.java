import java.io.*;
import java.util.zip.*;

public class VerifyMagiskZip {
    public static void main(String[] args) throws Exception {
        for (String path : args) {
            boolean hasScript = false, hasBinary = false, hasProp = false, hasCust = false;
            boolean hasPostFs = false, hasHuApk = false, hasPhoneApk = false, hasCleanCust = true, unixSh = true;
            int files = 0, dirs = 0;
            try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(new FileInputStream(path)))) {
                ZipEntry e;
                byte[] buf = new byte[65536];
                while ((e = zin.getNextEntry()) != null) {
                    if (e.isDirectory()) {
                        dirs++;
                        continue;
                    }
                    files++;
                    String name = e.getName();
                    boolean readText = name.endsWith("updater-script") || name.endsWith("update-binary")
                            || name.equals("module.prop") || name.endsWith(".sh");
                    ByteArrayOutputStream baos = readText ? new ByteArrayOutputStream() : null;
                    int n;
                    while ((n = zin.read(buf)) > 0) {
                        if (baos != null) baos.write(buf, 0, n);
                    }
                    if (name.endsWith(".sh") && baos != null && baos.toString("UTF-8").contains("\r\n")) {
                        unixSh = false;
                    }
                    if ("META-INF/com/google/android/updater-script".equals(name)) {
                        hasScript = baos.toString("UTF-8").contains("#MAGISK");
                    } else if ("META-INF/com/google/android/update-binary".equals(name)) {
                        String ub = baos.toString("UTF-8");
                        hasBinary = ub.contains("OUTFD=$2") && ub.contains("ZIPFILE=$3") && ub.contains("install_module");
                    } else if ("module.prop".equals(name)) {
                        String mp = baos.toString("UTF-8");
                        hasProp = mp.contains("id=") && mp.contains("versionCode=");
                    } else if ("customize.sh".equals(name)) {
                        String cs = baos.toString("UTF-8");
                        hasCust = true;
                        if (cs.contains("LocalVoipNotifService")) hasCleanCust = false;
                    } else if ("post-fs-data.sh".equals(name)) {
                        hasPostFs = true;
                    } else if ("system/priv-app/com.nwd.android.phone/com.nwd.android.phone.apk".equals(name)) {
                        hasHuApk = true;
                    } else if ("phone_companion/PassatB7_Phone_Assistant.apk".equals(name)) {
                        hasPhoneApk = true;
                    }
                }
            }
            System.out.println(
                    new File(path).getName()
                            + ": dirs=" + dirs
                            + " files=" + files
                            + " magiskScript=" + hasScript
                            + " officialUpdateBinary=" + hasBinary
                            + " moduleProp=" + hasProp
                            + " customizeSh=" + hasCust
                            + " postFs=" + hasPostFs
                            + " huApk=" + hasHuApk
                            + " phoneApk=" + hasPhoneApk
                            + " cleanCust=" + hasCleanCust
                            + " unixSh=" + unixSh
            );
            if (!hasScript || !hasBinary || !hasProp || !hasCust || !hasPostFs || !hasHuApk || !hasPhoneApk || !hasCleanCust || !unixSh) {
                System.exit(2);
            }
        }
    }
}
