package vn.unicom.thi360.attempt.analysis.domain;

public record LevelView(String code, Double rate, Double wilsonLower, Double wilsonUpper) {

    public boolean isEvaluated() {
        return code != null && !ExamLevelCalculator.NOT_ENOUGH_CODE.equals(code);
    }
}
