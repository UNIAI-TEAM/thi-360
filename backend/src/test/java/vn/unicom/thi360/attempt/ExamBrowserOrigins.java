package vn.unicom.thi360.attempt;

final class ExamBrowserOrigins {
    private ExamBrowserOrigins() {}

    static String origin(String surface) {
        int port = Integer.parseInt(System.getenv("EXAM_" + surface + "_PORT"));
        if (port < 1024 || port > 65535) throw new IllegalArgumentException("Invalid private port");
        return "http://localhost:" + port;
    }
}
