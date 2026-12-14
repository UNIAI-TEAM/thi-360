package vn.unicom.thi360.attempt.spi;

public record AnnouncementContent(String title, String body, ProductLink link) {

    public AnnouncementContent {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("title must not be blank");
        }
        if (body == null || body.isBlank()) {
            throw new IllegalArgumentException("body must not be blank");
        }
    }
}
