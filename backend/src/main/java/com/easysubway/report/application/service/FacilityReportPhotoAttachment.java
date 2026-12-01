package com.easysubway.report.application.service;

import java.util.Arrays;
import java.util.Objects;

record FacilityReportPhotoAttachment(
	String fileName,
	String contentType,
	byte[] storedBytes,
	byte[] thumbnailBytes,
	String sha256,
	long sizeBytes
) {
	FacilityReportPhotoAttachment {
		storedBytes = storedBytes == null ? null : storedBytes.clone();
		thumbnailBytes = thumbnailBytes == null ? null : thumbnailBytes.clone();
	}

	@Override
	public byte[] storedBytes() {
		return storedBytes == null ? null : storedBytes.clone();
	}

	@Override
	public byte[] thumbnailBytes() {
		return thumbnailBytes == null ? null : thumbnailBytes.clone();
	}

	@Override
	public boolean equals(Object other) {
		if (this == other) {
			return true;
		}
		if (!(other instanceof FacilityReportPhotoAttachment that)) {
			return false;
		}
		return sizeBytes == that.sizeBytes
			&& Objects.equals(fileName, that.fileName)
			&& Objects.equals(contentType, that.contentType)
			&& Arrays.equals(storedBytes, that.storedBytes)
			&& Arrays.equals(thumbnailBytes, that.thumbnailBytes)
			&& Objects.equals(sha256, that.sha256);
	}

	@Override
	public int hashCode() {
		int result = Objects.hash(fileName, contentType, sha256, sizeBytes);
		result = 31 * result + Arrays.hashCode(storedBytes);
		return 31 * result + Arrays.hashCode(thumbnailBytes);
	}

	@Override
	public String toString() {
		return "FacilityReportPhotoAttachment[fileName=" + fileName
			+ ", contentType=" + contentType
			+ ", storedBytes=" + (storedBytes == null ? "null" : "bytes[" + storedBytes.length + "]")
			+ ", thumbnailBytes=" + (thumbnailBytes == null ? "null" : "bytes[" + thumbnailBytes.length + "]")
			+ ", sha256=" + sha256
			+ ", sizeBytes=" + sizeBytes + "]";
	}
}
