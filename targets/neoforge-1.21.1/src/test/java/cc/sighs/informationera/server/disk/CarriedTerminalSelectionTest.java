package cc.sighs.informationera.server.disk;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CarriedTerminalSelectionTest {

    @Test
    void samePhysicalNetworkShowsOnlyOneStableTerminal() {
        CarriedTerminalSelection.Candidate later = candidate("terminal/a", "rs:net", 2, true);
        CarriedTerminalSelection.Candidate earlier = candidate("terminal/b", "rs:net", 1, true);
        CarriedTerminalSelection.Candidate other = candidate("terminal/c", "rs:other", 3, true);

        List<CarriedTerminalSelection.Candidate> selected = CarriedTerminalSelection.select(
                List.of(later, earlier, other), Set.of());

        assertEquals(List.of("terminal/b", "terminal/c"),
                selected.stream().map(CarriedTerminalSelection.Candidate::wireId).toList());
    }

    @Test
    void unavailableCandidateDoesNotHideTheNextTerminalOnTheSameNetwork() {
        CarriedTerminalSelection.Candidate broken = candidate("terminal/broken", "ae2:net", 1, false);
        CarriedTerminalSelection.Candidate working = candidate("terminal/working", "ae2:net", 2, true);

        List<CarriedTerminalSelection.Candidate> selected = CarriedTerminalSelection.select(
                List.of(broken, working), Set.of());

        assertEquals(1, selected.size());
        assertEquals("terminal/working", selected.get(0).wireId());
    }

    @Test
    void generatorAlreadyExposingTheNetworkBlocksEveryTerminalOnIt() {
        CarriedTerminalSelection.Candidate terminal = new CarriedTerminalSelection.Candidate(
                "terminal/rs", "rs:net", "1", true,
                Set.of("rs_controller:minecraft:overworld:1", "rs_network:x"));

        assertTrue(CarriedTerminalSelection.select(List.of(terminal),
                Set.of("rs_controller:minecraft:overworld:1")).isEmpty());
        assertTrue(CarriedTerminalSelection.select(List.of(terminal),
                Set.of("rs_network:x")).isEmpty());
    }

    @Test
    void unknownNetworkIdentityNeverMergesTwoDifferentTerminals() {
        CarriedTerminalSelection.Candidate first = new CarriedTerminalSelection.Candidate(
                "terminal/one", "terminal/one", "1", true, Set.of());
        CarriedTerminalSelection.Candidate second = new CarriedTerminalSelection.Candidate(
                "terminal/two", "terminal/two", "2", true, Set.of());

        List<CarriedTerminalSelection.Candidate> selected = CarriedTerminalSelection.select(
                List.of(first, second), Set.of());

        assertEquals(2, selected.size());
    }

    @Test
    void beyondDimensionsTerminalsOnSameNetShowOnlyOneDisk() {
        CarriedTerminalSelection.Candidate first = new CarriedTerminalSelection.Candidate(
                "terminal/bd/net/7", "beyonddimensions_net:7", "net:7", true,
                Set.of("beyonddimensions_net:7"));
        CarriedTerminalSelection.Candidate second = new CarriedTerminalSelection.Candidate(
                "terminal/bd/net/7", "beyonddimensions_net:7", "net:7", true,
                Set.of("beyonddimensions_net:7"));
        CarriedTerminalSelection.Candidate otherNet = new CarriedTerminalSelection.Candidate(
                "terminal/bd/net/8", "beyonddimensions_net:8", "net:8", true,
                Set.of("beyonddimensions_net:8"));

        List<CarriedTerminalSelection.Candidate> selected = CarriedTerminalSelection.select(
                List.of(first, second, otherNet), Set.of());

        assertEquals(2, selected.size());
        assertEquals("terminal/bd/net/7", selected.get(0).wireId());
        assertEquals("terminal/bd/net/8", selected.get(1).wireId());
    }

    @Test
    void beyondDimensionsGeneratorIdentityBlocksTerminalOnSameNet() {
        CarriedTerminalSelection.Candidate terminal = new CarriedTerminalSelection.Candidate(
                "terminal/bd/net/7", "beyonddimensions_net:7", "net:7", true,
                Set.of("beyonddimensions_net:7"));

        assertTrue(CarriedTerminalSelection.select(List.of(terminal),
                Set.of("beyonddimensions_net:7")).isEmpty());
        assertEquals(1, CarriedTerminalSelection.select(List.of(terminal),
                Set.of("beyonddimensions_net:8")).size());
    }

    private static CarriedTerminalSelection.Candidate candidate(String wireId, String network,
                                                                int selection, boolean available) {
        return new CarriedTerminalSelection.Candidate(wireId, network,
                Integer.toString(selection), available, Set.of(network));
    }
}
