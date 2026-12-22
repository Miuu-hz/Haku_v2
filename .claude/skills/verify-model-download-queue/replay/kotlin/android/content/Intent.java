package android.content;

/** Replay only: the stub in android.jar returns null from setAction, which ModelDownloadService.startIntent rejects. */
public class Intent {
  public Intent(Context context, Class<?> cls) {}

  public Intent setAction(String action) {
    return this;
  }
}
