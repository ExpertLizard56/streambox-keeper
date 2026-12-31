package io.github.expertlizard56.streamingboxkeeper;

/** TV & Remote: the TV, the remote running it, and what the remote's own buttons do. */
public class RemoteActivity extends Page {

    @Override
    void draw() {
        screen.start("TV & Remote", "This box's remote running your TV.");
        feature(Features.REMOTE, "Remote controls the TV",
                "When the TV is on another input, the remote's arrows, OK and Back go to the TV.", null);
        tvCard(false);
        inputCard(false);
        powerCard(false);
        micCard();
        screen.card("Disable remote buttons", "Such as an app button for an app you don't have.",
                BlockedKeys.describe(this), v -> open(BlockedKeysActivity.class));
        helperCard(false);
        screen.settle();
    }
}
