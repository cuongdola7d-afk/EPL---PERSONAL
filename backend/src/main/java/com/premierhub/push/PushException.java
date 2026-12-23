package com.premierhub.push;

/** A rule violation of the push API, mapped to an HTTP status and a stable code. */
public class PushException extends RuntimeException {
    private final int status;
    private final String code;

    public PushException(int status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }

    public int status() { return status; }
    public String code() { return code; }

    static String message(String code) {
        return switch (code) {
            case "PUSH_DISABLED" -> "Thông báo đẩy đang tắt.";
            case "DEVICE_COOKIE_REQUIRED" -> "Trình duyệt chưa có mã thiết bị. Hãy tải lại trang rồi thử lại.";
            case "ENDPOINT_NOT_ALLOWED" -> "Địa chỉ nhận thông báo không thuộc dịch vụ đẩy được hỗ trợ.";
            case "ENDPOINT_IN_USE" -> "Đăng ký thông báo này đã thuộc về một thiết bị khác.";
            case "INVALID_KEYS" -> "Khóa đăng ký thông báo không hợp lệ.";
            case "CLUB_NOT_FOUND" -> "Không tìm thấy câu lạc bộ ở mùa 2026/27.";
            case "FIXTURE_NOT_FOUND" -> "Không tìm thấy trận đấu ở mùa 2026/27.";
            case "FOLLOW_LIMIT" -> "Mỗi thiết bị theo dõi tối đa 20 câu lạc bộ.";
            case "MATCH_LIMIT" -> "Mỗi thiết bị bật chuông tối đa 50 trận chưa đá xong.";
            case "SUBSCRIPTION_REQUIRED" -> "Thiết bị này chưa bật nhận thông báo.";
            case "PUSH_INPUT" -> "Dữ liệu gửi lên không hợp lệ.";
            default -> "Không thể xử lý yêu cầu thông báo.";
        };
    }
}
