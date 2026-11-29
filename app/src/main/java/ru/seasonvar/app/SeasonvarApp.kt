package ru.seasonvar.app

import ru.seasonvar.tv.SeasonvarApplication

class SeasonvarApp : SeasonvarApplication() {
    override fun onMainProcessCreated() {
        startTvFeatures()
    }
}
