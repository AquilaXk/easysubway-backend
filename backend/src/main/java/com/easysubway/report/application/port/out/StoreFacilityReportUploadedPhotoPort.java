package com.easysubway.report.application.port.out;

import java.util.Arrays;
import java.util.Objects;

/**
 * Claims a previously uploaded report photo. The object key is the durable photo reference.
 * It must be validated before a report can attach the object.
 */
public interface StoreFacilityReportUploadedPhotoPort {

	void storeUploadedReportPhoto(StoreUploadedReportPhotoCommand command);

	record StoreUploadedReportPhotoCommand(
		String objectKey,
		byte[] bytes
	) {
		public StoreUploadedReportPhotoCommand {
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
			if (!(other instanceof StoreUploadedReportPhotoCommand that)) {
				return false;
			}
			return Objects.equals(objectKey, that.objectKey)
				&& Arrays.equals(bytes, that.bytes);
		}

		@Override
		public int hashCode() {
			int result = Objects.hash(objectKey);
			return 31 * result + Arrays.hashCode(bytes);
		}

		@Override
		public String toString() {
			return "StoreUploadedReportPhotoCommand[objectKey=" + objectKey
				+ ", bytes=" + (bytes == null ? "null" : "bytes[" + bytes.length + "]") + "]";
		}
	}
}
