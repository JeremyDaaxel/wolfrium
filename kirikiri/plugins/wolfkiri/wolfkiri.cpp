// Descifra los XP3 al leerlos, en codigo nativo. La regla se fija una vez, antes de abrir ningun archivo del juego,
// y despues solo se lee: varios hilos pueden descifrar a la vez.
#include "ncbind.hpp"
#include "reglas.h"
#include "adpcm.h"
#include <cstring>
#include <memory>

static ReglaXP3 regla;

static void TVP_tTVPXP3ArchiveExtractionFilter_CONVENTION filtro(tTVPXP3ExtractionFilterInfo *i) {
	if (i->SizeOfSelf != sizeof(tTVPXP3ExtractionFilterInfo)) return;
	descifraXP3(regla, i->FileHash, i->Offset, (uint8_t *)i->Buffer, i->BufferSize);
}

// Storages.reglaXP3(texto): activa el descifrado; devuelve si entendio la regla.
static bool reglaXP3(ttstr texto) {
	std::string t; // solo ASCII
	for (const tjs_char *p = texto.c_str(); *p; p++) t += (char)*p;
	if (!regla.lee(t.c_str())) return false;
	TVPSetXP3ArchiveExtractionFilter(filtro);
	return true;
}

NCB_ATTACH_FUNCTION(reglaXP3, Storages, reglaXP3);

#ifdef WOLFKIRI_PRUEBA_TOQUE
// Solo en el banco de pruebas de PC: un dedo fingido. tipo: 0 apoya, 1 suelta, 2 mueve; x, y de 0 a 1.
static void toquePrueba(tjs_int tipo, tjs_real x, tjs_real y) {
	auto f = (void (*)(int, double, double))GetProcAddress(GetModuleHandleW(nullptr), "WolfToquePrueba");
	if (f) f(tipo, x, y);
	else TVPThrowExceptionMessage(TJS_W("WolfToquePrueba no existe"));
}
NCB_ATTACH_FUNCTION(toquePrueba, Storages, toquePrueba);
// Lo escrito con el teclado de Android, por la misma entrada; "\b" borra y "\r" es Intro
static void teclaPrueba(ttstr texto) {
	auto f = (void (*)(const unsigned short *, int))GetProcAddress(GetModuleHandleW(nullptr), "WolfTexto");
	if (f) f((const unsigned short *)texto.c_str(), texto.GetLen());
	else TVPThrowExceptionMessage(TJS_W("WolfTexto no existe"));
}
NCB_ATTACH_FUNCTION(teclaPrueba, Storages, teclaPrueba);
#endif

#ifdef __ANDROID__
// Panel de la app: la pantalla pide el menu o pulsa una opcion; se atiende en el hilo del juego.
#include <jni.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>

static JavaVM *jvm = nullptr;
static jclass pantalla = nullptr;
static jmethodID recibe = nullptr, pideTexto = nullptr, teclado = nullptr;
static std::mutex cerrojo;
static std::vector<std::string> pedidos; // vacio: enviar el menu; "1,0,3": pulsar esa opcion
static std::atomic<bool> hay{false};

static void enviaMenu() {
	tTJSVariant v;
	try { TVPExecuteExpression(TJS_W("WolfKiri.texto()"), &v); } catch (...) { v = TJS_W(""); }
	const ttstr t(v);
	JNIEnv *e = nullptr;
	const bool ajeno = jvm->GetEnv((void **)&e, JNI_VERSION_1_6) == JNI_EDETACHED;
	if (ajeno && jvm->AttachCurrentThread(&e, nullptr) != JNI_OK) return;
	if (e) {
		jstring s = e->NewString((const jchar *)t.c_str(), t.GetLen());
		if (s) e->CallStaticVoidMethod(pantalla, recibe, s);
		if (e->ExceptionCheck()) e->ExceptionClear();
		if (s) e->DeleteLocalRef(s);
	}
	if (ajeno) jvm->DetachCurrentThread();
}

// System.inputString: la app muestra un cuadro para escribir y el juego espera. Al cancelar, void, como en Windows.
static tjs_error TJS_INTF_METHOD escribe(tTJSVariant *r, tjs_int n, tTJSVariant **p, iTJSDispatch2 *) {
	if (n < 1) return TJS_E_BADPARAMCOUNT;
	if (r) r->Clear();
	JNIEnv *e = nullptr;
	if (!jvm || !pideTexto || jvm->GetEnv((void **)&e, JNI_VERSION_1_6) != JNI_OK) return TJS_S_OK; // el hilo del juego es de Java
	jstring s[3];
	for (int i = 0; i < 3; i++) {
		const ttstr t(i < n && p[i]->Type() != tvtVoid ? ttstr(*p[i]) : ttstr());
		s[i] = e->NewString((const jchar *)t.c_str(), t.GetLen());
	}
	jstring v = s[0] && s[1] && s[2] ? (jstring)e->CallStaticObjectMethod(pantalla, pideTexto, s[0], s[1], s[2]) : nullptr;
	if (e->ExceptionCheck()) { e->ExceptionClear(); v = nullptr; }
	if (v) {
		const jchar *c = e->GetStringChars(v, nullptr);
		if (c) {
			if (r) *r = ttstr((const tjs_char *)c, (int)e->GetStringLength(v));
			e->ReleaseStringChars(v, c);
		}
		e->DeleteLocalRef(v);
	}
	for (int i = 0; i < 3; i++) if (s[i]) e->DeleteLocalRef(s[i]);
	return TJS_S_OK;
}
NCB_ATTACH_FUNCTION(inputString, System, escribe);

struct Panel : public tTVPContinuousEventCallbackIntf {
	void TJS_INTF_METHOD OnContinuousCallback(tjs_uint64) override {
		if (!hay.exchange(false)) return;
		std::vector<std::string> l;
		{ std::lock_guard<std::mutex> g(cerrojo); l.swap(pedidos); }
		for (const std::string &p : l) {
			if (p.empty()) { enviaMenu(); continue; }
			// p solo trae numeros y comas: se comprueba al recibirlo
			TVPExecuteExpression(ttstr(TJS_W("WolfKiri.pulsa(")) + ttstr(p.c_str()) + TJS_W(")"), (tTJSVariant *)nullptr);
		}
	}
};
static Panel panel;
static void ponPanel() { TVPAddContinuousEventHook(&panel); }
static void quitaPanel() { TVPRemoveContinuousEventHook(&panel); }
NCB_PRE_REGIST_CALLBACK(ponPanel);
NCB_POST_UNREGIST_CALLBACK(quitaPanel);

// El teclado del movil, para los cuadros de texto que dibuja el juego (form.cpp)
extern "C" void (*WolfTeclado)(bool si, int x, int y);
extern "C" void WolfTexto(const uint16_t *t, int n);
static void pideTeclado(bool si, int x, int y) {
	JNIEnv *e = nullptr;
	if (jvm->GetEnv((void **)&e, JNI_VERSION_1_6) != JNI_OK) return; // el hilo del juego es de Java
	e->CallStaticVoidMethod(pantalla, teclado, (jboolean)si, (jint)x, (jint)y);
	if (e->ExceptionCheck()) e->ExceptionClear();
}
extern "C" JNIEXPORT void JNICALL Java_org_wolfrium_kirikiri_JuegoActivity_escribe(JNIEnv *e, jclass, jstring teclas) {
	const jchar *c = teclas ? e->GetStringChars(teclas, nullptr) : nullptr;
	if (!c) return;
	WolfTexto(c, e->GetStringLength(teclas));
	e->ReleaseStringChars(teclas, c);
}

// Antes de que arranque el hilo del juego
extern "C" JNIEXPORT void JNICALL Java_org_wolfrium_kirikiri_JuegoActivity_prepara(JNIEnv *e, jclass c) {
	e->GetJavaVM(&jvm);
	pantalla = (jclass)e->NewGlobalRef(c);
	recibe = e->GetStaticMethodID(c, "recibeMenu", "(Ljava/lang/String;)V");
	pideTexto = e->GetStaticMethodID(c, "pideTexto", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;");
	teclado = e->GetStaticMethodID(c, "teclado", "(ZII)V");
	if (teclado) WolfTeclado = pideTeclado;
}

extern "C" JNIEXPORT void JNICALL Java_org_wolfrium_kirikiri_JuegoActivity_pide(JNIEnv *e, jclass c, jstring ruta) {
	std::string p;
	if (ruta) {
		const char *u = e->GetStringUTFChars(ruta, nullptr);
		if (!u) return;
		p = u;
		e->ReleaseStringUTFChars(ruta, u);
		if (p.find_first_not_of("0123456789,") != std::string::npos) return;
	}
	std::lock_guard<std::mutex> g(cerrojo);
	if (!recibe) return;
	pedidos.push_back(p);
	hay = true;
}
#endif

// Los WAV en MS ADPCM, que el motor no lee. Cada llamada descifra solo los bloques que hacen falta.
struct Cierra { void operator()(iTJSBinaryStream *s) const { s->Destruct(); } };
typedef std::unique_ptr<iTJSBinaryStream, Cierra> Archivo;
class LectorAdpcm : public tTVPWaveDecoder {
	Archivo s;
	AdpcmMS a;
	tjs_uint64 inicio, tam, pos = 0, cargado = ~(tjs_uint64)0;
	std::vector<uint8_t> crudo;
	std::vector<int16_t> pcm;
	unsigned listas = 0;
public:
	LectorAdpcm(Archivo &&f, const AdpcmMS &m, tjs_uint64 i, tjs_uint64 t)
		: s(std::move(f)), a(m), inicio(i), tam(t), crudo(m.bloque), pcm((size_t)m.porBloque * m.canales) {}
	void GetFormat(tTVPWaveFormat &f) override {
		f = tTVPWaveFormat();
		f.SamplesPerSec = a.frecuencia; f.Channels = a.canales; f.BitsPerSample = 16; f.BytesPerSample = 2;
		f.TotalSamples = a.muestras; f.TotalTime = a.muestras * 1000 / a.frecuencia; f.Seekable = true;
	}
	bool Render(void *buf, tjs_uint pide, tjs_uint &dadas) override {
		int16_t *d = (int16_t *)buf;
		for (dadas = 0; dadas < pide && pos < a.muestras; ) {
			const tjs_uint64 b = pos / a.porBloque;
			if (b != cargado) {
				const tjs_uint64 desde = b * a.bloque, queda = tam - desde;
				s->Seek(inicio + desde, TJS_BS_SEEK_SET);
				listas = a.descifra(crudo.data(), s->Read(crudo.data(), queda < a.bloque ? (tjs_uint)queda : a.bloque), pcm.data());
				cargado = b;
			}
			const unsigned en = (unsigned)(pos % a.porBloque);
			if (en >= listas) return false; // archivo cortado
			tjs_uint64 n = listas - en;
			if (n > pide - dadas) n = pide - dadas;
			if (n > a.muestras - pos) n = a.muestras - pos;
			memcpy(d + (size_t)dadas * a.canales, pcm.data() + (size_t)en * a.canales, (size_t)n * a.canales * 2);
			dadas += (tjs_uint)n; pos += n;
		}
		return pos < a.muestras;
	}
	bool SetPosition(tjs_uint64 p) override {
		if (p >= a.muestras) return false;
		pos = p;
		return true;
	}
};
class CreaAdpcm : public tTVPWaveDecoderCreator {
	tTVPWaveDecoder *Create(const ttstr &nombre, const ttstr &extension) override {
		if (extension != TJS_W(".wav")) return NULL;
		try { return abre(nombre); } catch (...) { return NULL; } // sin avisos: el motor prueba con el siguiente lector
	}
	tTVPWaveDecoder *abre(const ttstr &nombre) {
		Archivo s(TVPCreateStream(nombre));
		uint8_t c[12];
		if (!s || s->Read(c, 12) != 12 || memcmp(c, "RIFF", 4) || memcmp(c + 8, "WAVE", 4)) return NULL;
		const tjs_uint64 fin = s->GetSize();
		std::vector<uint8_t> f;
		uint32_t hechos = 0;
		for (tjs_uint64 p = 12; p + 8 <= fin; ) {
			s->Seek(p, TJS_BS_SEEK_SET);
			if (s->Read(c, 8) != 8) return NULL;
			const uint32_t n = AdpcmMS::u32(c + 4);
			p += 8;
			if (!memcmp(c, "data", 4)) {
				const tjs_uint64 t = n < fin - p ? n : fin - p;
				AdpcmMS a;
				if (f.empty() || !a.abre(f.data(), (unsigned)f.size(), t, hechos) || !a.muestras) return NULL;
				return new LectorAdpcm(std::move(s), a, p, t);
			}
			if (!memcmp(c, "fmt ", 4)) {
				if (n < 2 || n > 4096) return NULL;
				f.resize(n);
				if (s->Read(f.data(), n) != n || AdpcmMS::u16(f.data()) != 2) return NULL; // los demas formatos son del motor
			} else if (!memcmp(c, "fact", 4) && n >= 4) {
				uint8_t h[4];
				if (s->Read(h, 4) == 4) hechos = AdpcmMS::u32(h);
			}
			p += (tjs_uint64)n + (n & 1);
		}
		return NULL;
	}
};
static CreaAdpcm creaAdpcm;
static void ponAdpcm() { TVPRegisterWaveDecoderCreator(&creaAdpcm); }
NCB_PRE_REGIST_CALLBACK(ponAdpcm);

static void suelta() { TVPUnregisterWaveDecoderCreator(&creaAdpcm); TVPSetXP3ArchiveExtractionFilter(NULL); }
NCB_PRE_UNREGIST_CALLBACK(suelta);
