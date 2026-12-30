// Reglas de cifrado de los XP3. Sin dependencias del motor, para poder probarlas aparte (tools/kirikiri/prueba_cifrados.py).
// El texto de la regla lo escribe la app al importar (ReglaXp3.java, que explica cada forma).
#pragma once
#include <cstdint>
#include <cstddef>
#include <cstdlib>
#include <cstring>

struct ReglaXP3 {
	enum Clase { Ninguna, Xor, Suma, Resta, Lineal, Applique, Nephrite, Damegane, Hibiki, Exa, Okiba, HighRunning, Rhapsody, Flying, Seiten, Pinpoint, Stripe, Fate, Mizukake };
	Clase clase = Ninguna;
	int desplaza = 0;       // -1: solo la constante
	uint8_t constante = 0;
	uint8_t cero = 0;       // Lineal: lo que se usa si la clave sale 0
	uint32_t mascara[8] = {};

	bool lee(const char *t) {
		ReglaXP3 r;
		if (t[0] == 'L' && t[1] == ':') {
			t += 2;
			char *f;
			for (auto &m : r.mascara) { m = (uint32_t)strtoul(t, &f, 16); if (f == t || *f != ',') return false; t = f + 1; }
			r.constante = (uint8_t)strtol(t, &f, 10); if (*f != ',') return false;
			r.cero = (uint8_t)strtol(f + 1, nullptr, 10);
			r.clase = Lineal;
		} else if (t[0] == 'N' && t[1] == ':') {
			static const struct { const char *n; Clase c; } l[] = { {"applique", Applique}, {"nephrite", Nephrite}, {"damegane", Damegane}, {"hibiki", Hibiki}, {"exa", Exa}, {"okiba", Okiba},
				{"highrunning", HighRunning}, {"rhapsody", Rhapsody}, {"flying", Flying}, {"seiten", Seiten}, {"pinpoint", Pinpoint}, {"stripe", Stripe}, {"fate", Fate}, {"mizukake", Mizukake} };
			t += 2;
			const char *coma = strchr(t, ',');
			const size_t n = coma ? (size_t)(coma - t) : strlen(t);
			for (auto &x : l) if (strlen(x.n) == n && !strncmp(x.n, t, n)) r.clase = x.c;
			if (r.clase == Ninguna) return false;
			if (coma) r.constante = (uint8_t)strtol(coma + 1, nullptr, 10);
		} else {
			// "-1,c" es XOR con la constante sola; las demas que empiezan por menos restan
			r.clase = *t == '+' ? Suma : *t == '-' && strncmp(t, "-1,", 3) ? Resta : Xor;
			if (!strncmp(t, "--", 2)) return false;
			if (r.clase != Xor) t++;
			char *f;
			r.desplaza = (int)strtol(t, &f, 10); if (f == t || *f != ',' || r.desplaza < -1 || r.desplaza > 31) return false;
			r.constante = (uint8_t)strtol(f + 1, nullptr, 10);
		}
		*this = r;
		return true;
	}
};

inline void descifraXP3(const ReglaXP3 &r, uint32_t h, uint64_t pos, uint8_t *b, size_t n) {
	// Suma 0: la ponen los parches de traduccion para decir "este no va cifrado"; ningun archivo la tiene de verdad
	if (r.clase == ReglaXP3::Ninguna || !h) return;
	if (r.clase <= ReglaXP3::Lineal) {
		const uint32_t s = r.desplaza < 0 ? 0 : h >> r.desplaza;
		uint8_t k = r.constante;
		if (r.clase == ReglaXP3::Lineal) {
			for (int j = 0; j < 8; j++) { uint32_t x = h & r.mascara[j]; x ^= x >> 16; x ^= x >> 8; x ^= x >> 4; x ^= x >> 2; x ^= x >> 1; k ^= (uint8_t)((x & 1) << j); }
			if (!k) k = r.cero;
		} else k = (uint8_t)(r.clase == ReglaXP3::Xor ? s ^ k : r.clase == ReglaXP3::Suma ? k + s : k - s);
		if (k) for (size_t i = 0; i < n; i++) b[i] ^= k;
		return;
	}
	for (size_t i = 0; i < n; i++) {
		const uint64_t o = pos + i;
		uint32_t v = b[i];
		switch (r.clase) {
		case ReglaXP3::Applique: if (o >= 5) v ^= h >> 12; break;
		case ReglaXP3::Nephrite: v ^= o & 1 ? (uint32_t)o : h; break;
		case ReglaXP3::Damegane: v ^= o & 1 ? h : (uint32_t)o; break;
		case ReglaXP3::Hibiki: v ^= (o & 4) || o <= 0x64 ? h >> 5 : h >> 8; break;
		case ReglaXP3::Exa: v ^= h >> (o % 5); break;
		case ReglaXP3::Okiba: v ^= o < 0x65 ? h >> 4 : h >> (8 * (((o - 0x65) & 3) ^ 1)); break;
		case ReglaXP3::HighRunning: if ((h & 255) && o % (h & 255)) v ^= h; break;
		case ReglaXP3::Rhapsody: { const unsigned p = (unsigned)(o % 12); v ^= (p < 4 ? h : p < 8 ? 0x6E1DA9B2u : 0x0040C800u) >> (8 * (p & 3)); break; }
		case ReglaXP3::Flying: { const uint32_t x = h >> 8 & 255, s = h & 255 ? h & 7 : 7; v ^= x ? x : 0xF0; v = v >> s | v << (8 - s); break; }
		case ReglaXP3::Seiten: {
			const uint32_t c = h ^ (uint32_t)o;
			if (c & 2) { const uint32_t s = c & 0x18; v ^= c >> s | c >> (s & 8); }
			if (c & 4) v += c;
			if (c & 8) v -= c >> (c & 0x10);
			break;
		}
		case ReglaXP3::Pinpoint: { uint32_t s = 0; for (uint32_t x = v; x; x &= x - 1) s++; s &= 7; v = v << s | v >> (8 - s); break; }
		case ReglaXP3::Stripe: v = (v ^ r.constante) + 1; break;
		case ReglaXP3::Fate: v ^= 0x36; if (o == 0x13) v ^= 1; else if (o == 0x2EA29) v ^= 3; break;
		case ReglaXP3::Mizukake: if (o == 0x103) v--; v ^= 0xB6; if (o == 0x3F82) v ^= 1; else if (o == 0x83) v ^= 3; break;
		default: break;
		}
		b[i] = (uint8_t)v;
	}
}
