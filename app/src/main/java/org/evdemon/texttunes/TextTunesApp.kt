package org.evdemon.texttunes

import android.app.Application
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

class TextTunesApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // English text, Canadian catalog availability
        NewPipe.init(HttpDownloader.instance, Localization("en", "CA"), ContentCountry("CA"))
        Library.init(this)
    }
}
