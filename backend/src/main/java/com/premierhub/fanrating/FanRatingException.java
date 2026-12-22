package com.premierhub.fanrating;

import com.premierhub.fanrating.FanRatingData.ClubView;

/** Business rule failure with a stable code for the frontend. */
class FanRatingException extends RuntimeException {
    private final int status;
    private final String code;
    private final transient ClubView club;

    FanRatingException(int status, String code) { this(status, code, null); }

    FanRatingException(int status, String code, ClubView club) {
        super(code);
        this.status = status;
        this.code = code;
        this.club = club;
    }

    int status() { return status; }
    String code() { return code; }
    ClubView club() { return club; }

    static String message(String code) {
        return switch (code) {
            case "FAN_RATING_DISABLED" -> "Tính năng chấm điểm đang tắt.";
            case "FIXTURE_NOT_FOUND" -> "Không tìm thấy trận đấu mùa 2026/27.";
            case "CLUB_NOT_IN_FIXTURE" -> "CLB này không đá trận đó.";
            case "NOT_OPEN" -> "Trận chưa mở chấm điểm.";
            case "CLOSED" -> "Đã hết hạn chấm điểm trận này.";
            case "ALREADY_LOCKED" -> "Bạn đã chốt điểm cho đội này.";
            case "GUEST_COOKIE_REQUIRED" -> "Trình duyệt chưa có mã khách. Hãy tải lại trận đấu rồi chốt lại.";
            case "EMPTY_BALLOT" -> "Chấm ít nhất một cầu thủ.";
            case "DUPLICATE_PLAYER" -> "Mỗi cầu thủ chỉ được chấm một lần.";
            case "PLAYER_NOT_ELIGIBLE" -> "Có cầu thủ không thuộc danh sách được chấm.";
            case "INVALID_SCORE" -> "Điểm phải từ 1 đến 10, bước 0,5.";
            case "INVALID_GAMEWEEK" -> "Vòng đấu phải từ 1 đến 38.";
            case "FAN_RATING_RATE_LIMITED" -> "Bạn gửi quá nhiều lần. Vui lòng thử lại sau.";
            default -> "Thiếu hoặc sai dữ liệu yêu cầu.";
        };
    }
}
