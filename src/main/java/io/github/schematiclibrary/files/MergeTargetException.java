package io.github.schematiclibrary.files;

import java.io.IOException;

/**
 * A merge destination check failed before anything was written, so the merge can be fixed and
 * committed again without losing the user's choices.
 */
public class MergeTargetException extends IOException {
    public MergeTargetException(String message) { super(message); }
    public MergeTargetException(String message, Throwable cause) { super(message, cause); }
}
