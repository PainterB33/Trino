from trino_ml.data import birdset


def test_smoke_files_are_metadata_plus_one_shard() -> None:
    files = birdset.nes_files(smoke=True)
    assert len(files) == 4
    assert files[-1].endswith("NES_train_shard_0001.tar.gz")
    assert all("metadata" in f for f in files[:3])


def test_full_files_cover_all_splits() -> None:
    files = birdset.nes_files(smoke=False)
    assert len(files) == 3 + 13 + 8 + 1
    trains = [f for f in files if "_train_shard_" in f]
    tests = [f for f in files if "_test_shard_" in f]
    test5s = [f for f in files if "_test5s_shard_" in f]
    assert len(trains) == 13
    assert len(tests) == 8
    assert len(test5s) == 1
    # The _old parquet file is not downloaded
    assert not any("_old" in f for f in files)


def test_shard_names_are_zero_padded() -> None:
    names = birdset._shard_names("NES_train", 2)
    assert names == [
        "NES/NES_train_shard_0001.tar.gz",
        "NES/NES_train_shard_0002.tar.gz",
    ]
