package org.wolfnative.sample;

import android.media.MediaPlayer;

/** One BGS channel that is not the one in MainActivity's ambience fields (command 140 a[8], from 3.50 on). */
final class BackSound {
    MediaPlayer now, old;
    AudioFade fade = new AudioFade();
    String file = "";
    int number = -1, loopAsked, pan, oldPan;
    float pitch = 1;
    AudioLoop loop = AudioLoop.WHOLE;
    boolean cut;
    /** Pan, volume and frequency as Sys94, 97 and 98 give them back; a channel never used has three zeros. */
    int[] told = new int[3];
}
