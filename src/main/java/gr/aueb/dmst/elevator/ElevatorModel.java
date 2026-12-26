package gr.aueb.dmst.elevator;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Κλάση για τον ανελκυστήρα
public class ElevatorModel {
    // Όρια ορόφων
    public static final int MIN_FLOOR = 0;
    public static final int MAX_FLOOR = 200;

    // Επιτρεπτές κατευθύνσεις
    public enum Direction {
        UP,
        DOWN,
        IDLE
    }

    private final String id;
    private final Object stateLock = new Object(); // Για συγχρονισμό
    private final ExecutorService tripExecutor;  // Μία διαδρομή τη φορά

    private int currentFloor;
    private Direction direction;
    private boolean doorsOpen;
    private boolean moving;

    // Constructor στο ισόγειο (0)
    public ElevatorModel(String id) {
        this(id, MIN_FLOOR);
    }

    // Constructor με αρχικό όροφο
    public ElevatorModel(String id, int initialFloor) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Elevator id must not be null or blank");
        }
        validateFloor(initialFloor, "initialFloor");

        this.id = id;
        this.currentFloor = initialFloor;
        this.direction = Direction.IDLE;
        this.doorsOpen = false;
        this.moving = false;

        // Ένα thread ανά ασανσέρ
        this.tripExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "elevator-trip-" + this.id);
            t.setDaemon(true);
            return t;
        });
    }

    public String getId() {
        return id;
    }

    public int getCurrentFloor() {
        synchronized (stateLock) {
            return currentFloor;
        }
    }

    // Αλλάζει όροφο μόνο αν είναι σταματημένο με κλειστές πόρτες
    public void setCurrentFloor(int currentFloor) {
        validateFloor(currentFloor, "currentFloor");
        synchronized (stateLock) {
            if (moving || doorsOpen) {
                throw new IllegalStateException("Cannot change floor while moving or doors are open");
            }
            this.currentFloor = currentFloor;
        }
    }

    // Επιστρέφει την κατεύθυνση ως String για συμβατότητα με τον Dispatcher
    public String getDirection() {
        synchronized (stateLock) {
            return direction.name();
        }
    }

    // Αλλάζει κατεύθυνση μόνο αν οι πόρτες είναι κλειστές
    public void setDirection(Direction direction) {
        if (direction == null) {
            throw new IllegalArgumentException("Direction must not be null");
        }
        synchronized (stateLock) {
            if (direction != Direction.IDLE && doorsOpen) {
                throw new IllegalStateException("Cannot set moving direction while doors are open");
            }
            this.direction = direction;
        }
    }

    // Δέχεται και String για συμβατότητα με τα παλιά tests
    public void setDirection(String direction) {
        if (direction == null) {
            throw new IllegalArgumentException("Direction must not be null");
        }
        try {
            setDirection(Direction.valueOf(direction.trim().toUpperCase()));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid direction: " + direction);
        }
    }

    public boolean areDoorsOpen() {
        synchronized (stateLock) {
            return doorsOpen;
        }
    }

    // Ανοίγει/κλείνει πόρτες (όχι ενώ κινείται)
    public void setDoorsOpen(boolean doorsOpen) {
        synchronized (stateLock) {
            if (doorsOpen && moving) {
                throw new IllegalStateException("Cannot open doors while elevator is moving");
            }
            this.doorsOpen = doorsOpen;
            if (doorsOpen) {
                this.direction = Direction.IDLE;
            }
        }
    }

    public boolean isMoving() {
        synchronized (stateLock) {
            return moving;
        }
    }

    // Ορίζει αν κινείται (όχι με ανοιχτές πόρτες)
    public void setMoving(boolean moving) {
        synchronized (stateLock) {
            if (moving && doorsOpen) {
                throw new IllegalStateException("Cannot start moving while doors are open");
            }
            this.moving = moving;
            if (!moving) {
                this.direction = Direction.IDLE;
            }
        }
    }

    // Εκτελεί ασύγχρονα μια διαδρομή. Τελειώνει όταν κλείσουν οι πόρτες στον προορισμό (IDLE).
    public void processTrip(int pickupFloor, int targetFloor) {
        validateFloor(pickupFloor, "pickupFloor");
        validateFloor(targetFloor, "targetFloor");

        tripExecutor.submit(() -> {
            synchronized (stateLock) {
                moving = true;
                doorsOpen = false;
            }

            try {
                // Πάει στον όροφο παραλαβής
                if (getCurrentFloor() != pickupFloor) {
                    moveToFloor(pickupFloor);
                }

                // Επιβίβαση
                openDoorsForBoarding();

                // Πάει στον προορισμό
                if (getCurrentFloor() != targetFloor) {
                    moveToFloor(targetFloor);
                }

                // Αποβίβαση
                openDoorsForBoarding();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                System.err.printf("⚠️ Διακόπηκε η διαδρομή του ανελκυστήρα %s%n", id);
            } finally {
                // Επαναφορά σε στάση με κλειστές πόρτες
                synchronized (stateLock) {
                    doorsOpen = false;
                    moving = false;
                    direction = Direction.IDLE;
                }
            }
        });
    }

    // Ανοίγει πόρτες για 1 δευτερόλεπτο
    private void openDoorsForBoarding() throws InterruptedException {
        synchronized (stateLock) {
            moving = false;
            direction = Direction.IDLE;
            doorsOpen = true;
        }
        Thread.sleep(1000);
        synchronized (stateLock) {
            doorsOpen = false;
        }
    }

    // Κίνηση όροφο-όροφο
    private void moveToFloor(int target) throws InterruptedException {
        while (true) {
            synchronized (stateLock) {
                if (currentFloor == target) {
                    direction = Direction.IDLE;
                    moving = false;
                    return;
                }
                moving = true;
                doorsOpen = false;
                if (currentFloor < target) {
                    direction = Direction.UP;
                    currentFloor++;
                } else {
                    direction = Direction.DOWN;
                    currentFloor--;
                }
            }
            Thread.sleep(45);
        }
    }

    // Έλεγχος ορίων ορόφου
    private void validateFloor(int floor, String fieldName) {
        if (floor < MIN_FLOOR || floor > MAX_FLOOR) {
            throw new IllegalArgumentException(
                    fieldName + " must be between " + MIN_FLOOR + " and " + MAX_FLOOR);
        }
    }
}
