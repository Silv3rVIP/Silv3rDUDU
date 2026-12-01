import java.io.*;
import java.util.zip.*;

public class VerifyMagiskZip {
    public static void main(String[] args) throws Exception {
        for (String path : args) {
            boolean hasScript = false, hasBinary = false, hasProp = false, hasCust = false;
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
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    int n;
                    while ((n = zin.read(buf)) > 0) {
                        if (e.getName().endsWith("updater-script")
                                || e.getName().endsWith("update-binary")
                                || e.getName().equals("module.prop")) {
                            baos.write(buf, 0, n);
                        }
                    }
                    if ("META-INF/com/google/android/updater-script".equals(e.getName())) {
                        hasScript = baos.toString("UTF-8").contains("#MAGISK");
                    } else if ("META-INF/com/google/android/update-binary".equals(e.getName())) {
                        String ub = baos.toString("UTF-8");
                        hasBinary = ub.contains("OUTFD=$2") && ub.contains("ZIPFILE=$3") && ub.contains("install_module");
                    } else if ("module.prop".equals(e.getName())) {
                        String mp = baos.toString("UTF-8");
                        hasProp = mp.contains("id=") && mp.contains("versionCode=");
                    } else if ("customize.sh".equals(e.getName())) {
                        hasCust = true;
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
            );
            if (!hasScript || !hasBinary || !hasProp || !hasCust) {
                System.exit(2);
            }
        }
    }
}
