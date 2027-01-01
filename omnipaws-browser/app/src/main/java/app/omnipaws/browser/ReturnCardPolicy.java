package app.omnipaws.browser;

/** The cross-app system card never displays a page or account data. */
final class ReturnCardPolicy {
    private ReturnCardPolicy() {}

    static boolean mayOpen(boolean supported, boolean foreground, boolean current, boolean unlocked,
                           boolean inputBusy, boolean otherBusy, boolean sensitive) {
        return supported && foreground && current && unlocked && !inputBusy && !otherBusy && !sensitive;
    }

    static boolean mayEnter(boolean supported, boolean resumed, boolean focused, boolean current,
                            boolean unlocked, boolean alreadyRequested) {
        return supported && resumed && focused && current && unlocked && !alreadyRequested;
    }

    static boolean mayStay(boolean inSystemWindow, boolean requested, boolean current, boolean unlocked) {
        return inSystemWindow && requested && current && unlocked;
    }
}
