package nafa.nekolabs.launcher;

final class Versions {
    /** True kalau versi remote (tag rilis, mis. "v1.2.1") lebih baru dari versi terpasang. */
    static boolean isNewer(String remote, String local) {
        String[] a = parts(remote), b = parts(local);
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            long x = i < a.length ? Long.parseLong(a[i]) : 0;
            long y = i < b.length ? Long.parseLong(b[i]) : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    private static String[] parts(String v) {
        String s = v == null ? "" : v.replaceFirst("^[^0-9]*", "").split("[^0-9.]", 2)[0];
        return s.isEmpty() ? new String[0] : s.split("\\.+");
    }
}
