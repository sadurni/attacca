// Attacca TV as a Kodi screensaver (Kodi 18 "Leia", the last for the Raspberry Pi 1): while it shows,
// Attacca O'rama, Attacca World or Art-tacca as Attacca makes them (on the computer or the phone),
// alone or side by side (the "view" setting), painted here with OpenGL ES 2.0.
#include "gles.h"
#include "show.h"

#include <kodi/General.h>
#include <kodi/addon-instance/Screensaver.h>

#include <GLES2/gl2.h>

#include <exception>

class AttaccaTv : public kodi::addon::CAddonBase, public kodi::addon::CInstanceScreensaver {
public:
    // (Nothing may leave these for Kodi: an error is written to Kodi's log, and the screensaver stays
    // dark or stops, Kodi going on.)
    bool Start() override {
        try {
            bool spanish = kodi::GetLanguage(LANG_FMT_ISO_639_1, false) == "es";
            // The views in the settings' order: O'rama, World, Art-tacca, then two or three together.
            static const int VIEWS[7] = {atv::ORAMA, atv::WORLD, atv::ART, atv::ORAMA | atv::WORLD, atv::WORLD | atv::ART,
                                         atv::ORAMA | atv::ART, atv::ORAMA | atv::WORLD | atv::ART};
            int choice = kodi::GetSettingInt("view");
            show_ = new atv::Show(spanish, VIEWS[choice >= 0 && choice < 7 ? choice : 0]);
            show_->link().onError = [](const std::string &what) { kodi::Log(ADDON_LOG_ERROR, "Attacca TV: %s", what.c_str()); };
            show_->world().onError = [](const char *what) { kodi::Log(ADDON_LOG_ERROR, "Attacca TV: %s", what); };
            show_->start();
            if (!gl_.init()) {
                kodi::Log(ADDON_LOG_ERROR, "Attacca TV: no OpenGL ES program");
                return false;
            }
            return true;
        } catch (const std::exception &e) {
            kodi::Log(ADDON_LOG_ERROR, "Attacca TV: start: %s", e.what());
        } catch (...) {
            kodi::Log(ADDON_LOG_ERROR, "Attacca TV: start failed");
        }
        return false;
    }

    void Stop() override {
        try {
            gl_.release();
            if (show_) show_->world().releaseGl();
            if (show_) {
                show_->stop();
                delete show_;
                show_ = nullptr;
            }
        } catch (...) {
            kodi::Log(ADDON_LOG_ERROR, "Attacca TV: stop failed");
        }
    }

    void Render() override {
        try {
            paint();
        } catch (const std::exception &e) {
            if (renderErrors_++ < 20) kodi::Log(ADDON_LOG_ERROR, "Attacca TV: render: %s", e.what());
        } catch (...) {
            if (renderErrors_++ < 20) kodi::Log(ADDON_LOG_ERROR, "Attacca TV: render failed");
        }
    }

private:
    void paint() {
        if (show_) atv::paintScreen(*show_, gl_, batch_, X(), Y(), Width(), Height());
    }

    atv::Show *show_ = nullptr;
    int renderErrors_ = 0;
    atv::Gles gl_;
    atv::Batch batch_;
};

ADDONCREATOR(AttaccaTv)
