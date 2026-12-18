package com.attia.advanced_auth_api.media;

/** Reads the orientation tag (0x0112) of a JPEG's EXIF block; 1 when there is none or it cannot be parsed. */
final class ExifOrientation {
	private ExifOrientation() {
	}

	static int read(byte[] b) {
		try {
			int pos = 2;
			while (pos + 4 < b.length && (b[pos] & 0xff) == 0xff) {
				int marker = b[pos + 1] & 0xff;
				int length = ((b[pos + 2] & 0xff) << 8) | (b[pos + 3] & 0xff);
				if (marker == 0xe1 && length > 16 && b[pos + 4] == 'E' && b[pos + 5] == 'x' && b[pos + 6] == 'i'
						&& b[pos + 7] == 'f') {
					return readTiff(b, pos + 10);
				}
				if (marker == 0xda) {
					break;
				}
				pos += 2 + length;
			}
		} catch (RuntimeException ex) {
			return 1;
		}
		return 1;
	}

	private static int readTiff(byte[] b, int tiff) {
		boolean little = b[tiff] == 'I';
		int ifd = tiff + (int) number(b, tiff + 4, 4, little);
		int entries = (int) number(b, ifd, 2, little);
		for (int i = 0; i < entries; i++) {
			int entry = ifd + 2 + i * 12;
			if (number(b, entry, 2, little) == 0x0112) {
				return (int) number(b, entry + 8, 2, little);
			}
		}
		return 1;
	}

	private static long number(byte[] b, int offset, int size, boolean little) {
		long value = 0;
		for (int i = 0; i < size; i++) {
			int octet = b[offset + (little ? size - 1 - i : i)] & 0xff;
			value = (value << 8) | octet;
		}
		return value;
	}
}
