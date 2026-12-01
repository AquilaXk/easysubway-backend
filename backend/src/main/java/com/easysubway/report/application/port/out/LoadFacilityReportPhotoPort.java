package com.easysubway.report.application.port.out;

import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * Loads stored report photos by object key.
 * Contract marker: photo bytes must only be loaded through authorized review or receipt-token flows.
 */
public interface LoadFacilityReportPhotoPort {

	Optional<LoadedFacilityReportPhoto> loadFacilityReportPhoto(String objectKey);

	record LoadedFacilityReportPhoto(
		String contentType,
		byte[] bytes
	) {
		public LoadedFacilityReportPhoto {
			bytes = bytes == null ? null : bytes.clone();
		}

		@Override
		public byte[] bytes() {
			return bytes == null ? null : bytes.clone();
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) {
				return true;
			}
			if (!(other instanceof LoadedFacilityReportPhoto that)) {
				return false;
			}
			return Objects.equals(contentType, that.contentType)
				&& Arrays.equals(bytes, that.bytes);
		}

		@Override
		public int hashCode() {
			int result = Objects.hash(contentType);
			return 31 * result + Arrays.hashCode(bytes);
		}

		@Override
		public String toString() {
			return "LoadedFacilityReportPhoto[contentType=" + contentType
				+ ", bytes=" + (bytes == null ? "null" : "bytes[" + bytes.length + "]") + "]";
		}
	}
}
