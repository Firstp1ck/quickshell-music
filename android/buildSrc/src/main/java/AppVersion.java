import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The app's version, taken from the desktop player's version.py. */
public record AppVersion(String name, int code) {
    private static final Pattern ASSIGNMENT =
            Pattern.compile("^__version__\\s*=\\s*\"([^\"]*)\"\\s*$", Pattern.MULTILINE);
    private static final Pattern NUMBERS =
            Pattern.compile("(0|[1-9][0-9]{0,5})\\.(0|[1-9][0-9]?)\\.(0|[1-9][0-9]?)");
    // Android rejects version codes above 2100000000.
    private static final int MAX_MAJOR = 209_999;

    /**
     * Reads version.py's content.
     *
     * @throws IllegalArgumentException if there is no single version, or {@link #of} rejects it
     */
    public static AppVersion parse(String source) {
        Matcher match = ASSIGNMENT.matcher(source);
        if (!match.find()) {
            throw new IllegalArgumentException("version.py has no __version__ = \"X.Y.Z\" line");
        }
        String name = match.group(1);
        if (match.find()) {
            throw new IllegalArgumentException("version.py sets __version__ more than once");
        }
        return of(name);
    }

    /**
     * Computes major * 10000 + minor * 100 + patch.
     *
     * @throws IllegalArgumentException if the version is not X.Y.Z, minor or patch is above 99,
     *     or the result is not a valid Android version code
     */
    public static AppVersion of(String name) {
        Matcher match = NUMBERS.matcher(name);
        if (!match.matches()) {
            throw new IllegalArgumentException(
                    "Version \"" + name + "\" must be X.Y.Z without leading zeros, with minor and patch at most 99");
        }
        int major = Integer.parseInt(match.group(1));
        int code = major * 10_000 + Integer.parseInt(match.group(2)) * 100 + Integer.parseInt(match.group(3));
        if (major > MAX_MAJOR || code == 0) {
            throw new IllegalArgumentException("Version \"" + name + "\" has no valid Android version code");
        }
        return new AppVersion(name, code);
    }
}
