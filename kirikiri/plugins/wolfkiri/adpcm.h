// MS ADPCM (WAV con formato 2): lo que en Windows leia wumsadp.dll. Solo la cuenta; no depende del motor.
#pragma once
#include <cstdint>
#include <vector>

struct AdpcmMS {
	unsigned canales = 0, frecuencia = 0, bloque = 0, porBloque = 0; // porBloque: muestras por canal en cada bloque
	std::vector<int16_t> coef; // pares
	uint64_t muestras = 0;     // por canal, en todo el archivo

	static unsigned u16(const uint8_t *p) { return p[0] | p[1] << 8; }
	static int s16(const uint8_t *p) { return (int16_t)u16(p); }
	static uint32_t u32(const uint8_t *p) { return u16(p) | (uint32_t)u16(p + 2) << 16; }

	// f: contenido del trozo "fmt "; datos: tamano del trozo "data"; hechos: valor de "fact" (0 si no hay)
	bool abre(const uint8_t *f, unsigned tam, uint64_t datos, uint32_t hechos) {
		if (tam < 22 || u16(f) != 2) return false;
		canales = u16(f + 2); frecuencia = u32(f + 4); bloque = u16(f + 12);
		porBloque = u16(f + 18);
		const unsigned n = u16(f + 20);
		if ((canales != 1 && canales != 2) || !frecuencia || u16(f + 14) != 4 || !n || tam < 22 + n * 4 || bloque < 7 * canales) return false;
		const unsigned caben = (bloque - 7 * canales) * 2 / canales + 2;
		if (porBloque < 2 || porBloque > caben) porBloque = caben;
		coef.clear();
		for (unsigned i = 0; i < n * 2; i++) coef.push_back((int16_t)s16(f + 22 + i * 2));
		muestras = datos / bloque * porBloque + enTrozo((unsigned)(datos % bloque));
		if (hechos && hechos < muestras) muestras = hechos;
		return true;
	}
	// Muestras por canal de un bloque cortado
	unsigned enTrozo(unsigned bytes) const {
		if (bytes < 7 * canales) return 0;
		const unsigned n = (bytes - 7 * canales) * 2 / canales + 2;
		return n < porBloque ? n : porBloque;
	}
	// Un bloque a PCM de 16 bits intercalado. Devuelve las muestras por canal.
	unsigned descifra(const uint8_t *b, unsigned bytes, int16_t *sal) const {
		const unsigned n = enTrozo(bytes);
		if (!n) return 0;
		static const int paso[16] = {230, 230, 230, 230, 307, 409, 512, 614, 768, 614, 512, 409, 307, 230, 230, 230};
		int c1[2], c2[2], delta[2], a[2], z[2];
		for (unsigned c = 0; c < canales; c++) {
			unsigned k = b[c];
			if (k * 2 >= coef.size()) k = 0;
			c1[c] = coef[k * 2]; c2[c] = coef[k * 2 + 1];
			delta[c] = s16(b + canales + c * 2);
			a[c] = s16(b + canales * 3 + c * 2);
			z[c] = s16(b + canales * 5 + c * 2);
			sal[c] = (int16_t)z[c]; sal[canales + c] = (int16_t)a[c];
		}
		const uint8_t *p = b + canales * 7;
		for (unsigned i = 0; i < (n - 2) * canales; i++) {
			const unsigned c = canales == 2 ? i & 1 : 0, m = i & 1 ? p[i / 2] & 15 : p[i / 2] >> 4;
			int64_t v = ((int64_t)a[c] * c1[c] + (int64_t)z[c] * c2[c]) / 256 + (int64_t)(m & 8 ? (int)m - 16 : (int)m) * delta[c];
			if (v > 32767) v = 32767; else if (v < -32768) v = -32768;
			z[c] = a[c]; a[c] = (int)v;
			sal[canales * 2 + i] = (int16_t)v;
			delta[c] = paso[m] * delta[c] / 256;
			if (delta[c] < 16) delta[c] = 16;
		}
		return n;
	}
};
