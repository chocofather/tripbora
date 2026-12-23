import com.tripbora.operations.application.DestinationDeletionService;
import com.tripbora.service.destination.DestinationBookmarkService;
import com.tripbora.service.destination.DestinationService;

/** X2 조율 서비스의 Spring 트랜잭션 프록시로 합성 시나리오를 실행한다. */
public class X2Verification {
    public static void main(String[] args) throws Exception {
        X1Verification.run(args, "X2", (dependencies, stage) -> {
            if (!stage.equals("candidate")) throw new IllegalArgumentException("Expected X2 candidate");
            var catalog = new DestinationService(dependencies.mapper(), dependencies.images(), null,
                    null, null, null, null, null, null);
            var coordinator = dependencies.proxy(new DestinationDeletionService(
                    catalog, new DestinationBookmarkService(dependencies.bookmarks()),
                    dependencies.images(), dependencies.comments(), dependencies.stops()));
            return new X1Verification.Deletion(coordinator::deleteById, coordinator::deleteByIds);
        });
    }
}
