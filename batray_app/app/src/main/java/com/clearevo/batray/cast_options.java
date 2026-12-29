package com.clearevo.batray;

import android.content.Context;

import androidx.annotation.Keep;

import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.framework.CastOptions;
import com.google.android.gms.cast.framework.OptionsProvider;
import com.google.android.gms.cast.framework.SessionProvider;
import com.google.android.gms.cast.framework.media.CastMediaOptions;

import org.jspecify.annotations.Nullable;

import java.util.List;

// Named in the manifest: what Google's cast library is to use. The TV's own media player, as in a browser; no
// notification of its own beside the service's.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
@Keep
public final class cast_options implements OptionsProvider {
    @Override
    public CastOptions getCastOptions(Context c) {
        return new CastOptions.Builder().setReceiverApplicationId(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID).setStopReceiverApplicationWhenEndingSession(true)
                .setCastMediaOptions(new CastMediaOptions.Builder().setNotificationOptions(null).setMediaSessionEnabled(false).build()).build();
    }

    @Override
    public @Nullable List<SessionProvider> getAdditionalSessionProviders(Context c) {
        return null;
    }
}
