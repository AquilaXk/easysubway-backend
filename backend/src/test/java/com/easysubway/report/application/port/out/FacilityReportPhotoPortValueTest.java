package com.easysubway.report.application.port.out;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FacilityReportPhotoPortValueTest {
	@Test
	void photoByteValuesPreserveNullAndDefensivelyCopy() {
		byte[] bytes = {1, 2};
		var loaded = new LoadFacilityReportPhotoPort.LoadedFacilityReportPhoto("image/jpeg", bytes);
		bytes[0] = 9;
		assertThat(loaded.bytes()).containsExactly(1, 2);
		loaded.bytes()[1] = 8;
		assertThat(loaded.bytes()).containsExactly(1, 2);
		assertThat(new LoadFacilityReportPhotoPort.LoadedFacilityReportPhoto("image/jpeg", null).bytes()).isNull();

		byte[] stored = {3}, thumbnail = {4};
		var command = new StoreFacilityReportPhotoPort.StoreFacilityReportPhotoCommand("id", "name", "image/jpeg", stored, thumbnail, "hash", 1);
		stored[0] = 9;
		thumbnail[0] = 9;
		assertThat(command.storedBytes()).containsExactly(3);
		assertThat(command.thumbnailBytes()).containsExactly(4);
		command.storedBytes()[0] = 8;
		command.thumbnailBytes()[0] = 8;
		assertThat(command.storedBytes()).containsExactly(3);
		assertThat(command.thumbnailBytes()).containsExactly(4);
		var nullCommand = new StoreFacilityReportPhotoPort.StoreFacilityReportPhotoCommand("id", "name", "image/jpeg", null, null, "hash", 1);
		assertThat(nullCommand.storedBytes()).isNull();
		assertThat(nullCommand.thumbnailBytes()).isNull();

		byte[] uploaded = {5};
		var upload = new StoreFacilityReportUploadedPhotoPort.StoreUploadedReportPhotoCommand("key", uploaded);
		uploaded[0] = 9;
		assertThat(upload.bytes()).containsExactly(5);
		upload.bytes()[0] = 8;
		assertThat(upload.bytes()).containsExactly(5);
		assertThat(new StoreFacilityReportUploadedPhotoPort.StoreUploadedReportPhotoCommand("key", null).bytes()).isNull();
	}

	@Test
	void photoByteValuesSupportContentEqualsHashCodeAndSafeToString() {
		var loadedA = new LoadFacilityReportPhotoPort.LoadedFacilityReportPhoto("image/jpeg", new byte[] {1, 2});
		var loadedSame = new LoadFacilityReportPhotoPort.LoadedFacilityReportPhoto("image/jpeg", new byte[] {1, 2});
		var loadedDiffType = new LoadFacilityReportPhotoPort.LoadedFacilityReportPhoto("image/png", new byte[] {1, 2});
		var loadedDiffBytes = new LoadFacilityReportPhotoPort.LoadedFacilityReportPhoto("image/jpeg", new byte[] {1, 3});
		var loadedNull = new LoadFacilityReportPhotoPort.LoadedFacilityReportPhoto("image/jpeg", null);
		assertThat(loadedA)
			.isEqualTo(loadedA)
			.isEqualTo(loadedSame)
			.hasSameHashCodeAs(loadedSame)
			.isNotEqualTo("not-a-photo")
			.isNotEqualTo(loadedDiffType)
			.isNotEqualTo(loadedDiffBytes)
			.isNotEqualTo(loadedNull);
		assertThat(loadedA.toString()).contains("bytes[2]");
		assertThat(loadedNull.toString()).contains("bytes=null");

		var cmdA = new StoreFacilityReportPhotoPort.StoreFacilityReportPhotoCommand(
			"r1", "a.jpg", "image/jpeg", new byte[] {1}, new byte[] {2}, "sha1", 10L);
		var cmdSame = new StoreFacilityReportPhotoPort.StoreFacilityReportPhotoCommand(
			"r1", "a.jpg", "image/jpeg", new byte[] {1}, new byte[] {2}, "sha1", 10L);
		var cmdNull = new StoreFacilityReportPhotoPort.StoreFacilityReportPhotoCommand(
			"r1", "a.jpg", "image/jpeg", null, null, "sha1", 10L);
		assertThat(cmdA)
			.isEqualTo(cmdA)
			.isEqualTo(cmdSame)
			.hasSameHashCodeAs(cmdSame)
			.isNotEqualTo("not-a-cmd")
			.isNotEqualTo(new StoreFacilityReportPhotoPort.StoreFacilityReportPhotoCommand(
				"r1", "a.jpg", "image/jpeg", new byte[] {1}, new byte[] {2}, "sha1", 11L))
			.isNotEqualTo(new StoreFacilityReportPhotoPort.StoreFacilityReportPhotoCommand(
				"r2", "a.jpg", "image/jpeg", new byte[] {1}, new byte[] {2}, "sha1", 10L))
			.isNotEqualTo(new StoreFacilityReportPhotoPort.StoreFacilityReportPhotoCommand(
				"r1", "b.jpg", "image/jpeg", new byte[] {1}, new byte[] {2}, "sha1", 10L))
			.isNotEqualTo(new StoreFacilityReportPhotoPort.StoreFacilityReportPhotoCommand(
				"r1", "a.jpg", "image/png", new byte[] {1}, new byte[] {2}, "sha1", 10L))
			.isNotEqualTo(new StoreFacilityReportPhotoPort.StoreFacilityReportPhotoCommand(
				"r1", "a.jpg", "image/jpeg", new byte[] {9}, new byte[] {2}, "sha1", 10L))
			.isNotEqualTo(new StoreFacilityReportPhotoPort.StoreFacilityReportPhotoCommand(
				"r1", "a.jpg", "image/jpeg", new byte[] {1}, new byte[] {9}, "sha1", 10L))
			.isNotEqualTo(new StoreFacilityReportPhotoPort.StoreFacilityReportPhotoCommand(
				"r1", "a.jpg", "image/jpeg", new byte[] {1}, new byte[] {2}, "sha2", 10L));
		assertThat(cmdA.toString()).contains("storedBytes=bytes[1]", "thumbnailBytes=bytes[1]");
		assertThat(cmdNull.toString()).contains("storedBytes=null", "thumbnailBytes=null");

		var upA = new StoreFacilityReportUploadedPhotoPort.StoreUploadedReportPhotoCommand("k1", new byte[] {5, 6});
		var upSame = new StoreFacilityReportUploadedPhotoPort.StoreUploadedReportPhotoCommand("k1", new byte[] {5, 6});
		var upDiffKey = new StoreFacilityReportUploadedPhotoPort.StoreUploadedReportPhotoCommand("k2", new byte[] {5, 6});
		var upDiffBytes = new StoreFacilityReportUploadedPhotoPort.StoreUploadedReportPhotoCommand("k1", new byte[] {5, 7});
		var upNull = new StoreFacilityReportUploadedPhotoPort.StoreUploadedReportPhotoCommand("k1", null);
		assertThat(upA)
			.isEqualTo(upA)
			.isEqualTo(upSame)
			.hasSameHashCodeAs(upSame)
			.isNotEqualTo("not-upload")
			.isNotEqualTo(upDiffKey)
			.isNotEqualTo(upDiffBytes)
			.isNotEqualTo(upNull);
		assertThat(upA.toString()).contains("bytes[2]");
		assertThat(upNull.toString()).contains("bytes=null");
	}
}
