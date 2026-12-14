package vn.unicom.thi360.attempt.spi;

public record ProductLink(String type, String code) {

    public ProductLink {
        if (type == null || (!"EXAM".equals(type) && !"BUNDLE".equals(type))) {
            throw new IllegalArgumentException("type must be EXAM or BUNDLE");
        }
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("code must not be blank");
        }
    }
}
