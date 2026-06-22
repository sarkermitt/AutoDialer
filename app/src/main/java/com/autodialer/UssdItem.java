package com.autodialer;

public class UssdItem {
    private String label;
    private String code;
    private boolean enabled;

    public UssdItem(String label, String code, boolean enabled) {
        this.label = label;
        this.code = code;
        this.enabled = enabled;
    }

    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String serialize() {
        return label + "|||" + code + "|||" + (enabled ? "1" : "0");
    }

    public static UssdItem deserialize(String s) {
        String[] parts = s.split("\\|\\|\\|", -1);
        if (parts.length < 2) return null;
        boolean enabled = parts.length > 2 && "1".equals(parts[2]);
        return new UssdItem(parts[0], parts[1], enabled);
    }
}
