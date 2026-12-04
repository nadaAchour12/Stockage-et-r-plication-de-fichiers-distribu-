package dfs.client;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.TimeUnit;

class EndToEndTest {
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void clusterScenario() throws Exception {
        EndToEndHarness.run();
    }
}
