/** X1 완료본의 관리자 삭제 진입점으로 X2 합성 시나리오를 실행한다. */
public class X2Verification {
    public static void main(String[] args) throws Exception {
        X1Verification.run(args, "X2", (dependencies, stage) -> {
            if (!stage.equals("baseline")) throw new IllegalArgumentException("Expected X2 baseline");
            return X1Verification.legacyDeletion(dependencies, "candidate");
        });
    }
}
