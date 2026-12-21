package dev.pgrazor;

/** The saved order of the map buttons. Pure Java, so the tests and the backup rules can use it. */
final class RailOrder {
    private RailOrder() {}
    static final int COUNT = 14;

    /** Unknown or repeated IDs are dropped; missing ones follow in the first order. */
    static int[] parse(String saved) {
        String[] parts = saved == null || saved.isEmpty() ? new String[0] : saved.split(",", -1);
        int[] ids = new int[parts.length];
        for (int i = 0; i < ids.length; i++) try { ids[i] = Integer.parseInt(parts[i].trim()); } catch (NumberFormatException skip) { ids[i] = -1; }
        return normal(ids);
    }
    static int[] normal(int[] ids) {
        int[] out = new int[COUNT]; int n = 0, seen = 0;
        if (ids != null) for (int id : ids) if (id >= 0 && id < COUNT && (seen & 1 << id) == 0) { seen |= 1 << id; out[n++] = id; }
        for (int id = 0; id < COUNT; id++) if ((seen & 1 << id) == 0) out[n++] = id;
        return out;
    }
    static String text(int[] ids) {
        StringBuilder s = new StringBuilder();
        for (int id : ids) { if (s.length() > 0) s.append(','); s.append(id); }
        return s.toString();
    }
}
