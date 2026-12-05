namespace TunesLinkBridge;

internal static partial class BridgeSelfTest
{
    private static void TestCollectionBrowsing()
    {
        Ensure(ItunesController.QueueOrder(6, 2, false, "off").SequenceEqual([2, 3, 4, 5]),
            "starting in the middle ends at the collection end with repeat off");
        Ensure(ItunesController.QueueOrder(6, 4, false, "off").SequenceEqual([4, 5]),
            "reselection starts a new native queue at the selected track");
        Ensure(ItunesController.QueueOrder(6, 2, false, "all").SequenceEqual([2, 3, 4, 5, 0, 1]),
            "repeat all includes the entire collection in its cyclic order");
        Ensure(ItunesController.QueueOrder(6, 2, true, "off").Order().SequenceEqual([0, 1, 2, 3, 4, 5]),
            "shuffle can reach every track including tracks before the selection");
        Ensure(ItunesController.QueueOrder(6, 2, false, "one").SequenceEqual([2, 3, 4, 5]),
            "repeat one retains normal forward order for manual Next");

        LibraryTrack[] tracks = Enumerable.Range(0, 121).Select(index => new LibraryTrack(
            index.ToString(System.Globalization.CultureInfo.InvariantCulture), "Song", "Performer",
            "Album " + (index / 2).ToString("D3", System.Globalization.CultureInfo.InvariantCulture),
            8, 1, 1, "", "Artist")).ToArray();
        LibraryCollectionPage first = CollectionAlbums.Page(tracks, "", 0, 60, "r1");
        LibraryCollectionPage last = CollectionAlbums.Page(tracks, "", 60, 60, "r1");
        Ensure(first.Total == 61 && first.Items.Count == 60 && first.HasMore
            && last.Items.Count == 1 && !last.HasMore, "albums paginate as albums, not track-page fragments");
        LibraryTrack[] sameTitles = [tracks[0], tracks[0] with { Id = "other", AlbumArtist = "Other artist" }];
        Ensure(CollectionAlbums.Page(sameTitles, "", 0, 60, "r1").Total == 2,
            "same-title albums by different album artists stay separate");
        Ensure(CollectionAlbums.Page(tracks, "Album 060", 0, 60, "r1").Total == 1,
            "scoped album search");
        Ensure(CollectionAlbums.Page(tracks, "", int.MaxValue, 60, "r1").Items.Count == 0,
            "scoped album offsets beyond the end are safe");
        TestCollectionSections(tracks);
    }

    private static void TestCollectionSections(LibraryTrack[] tracks)
    {
        Ensure(LibraryGrouping.SectionLabel("The Beatles", ignoreLeadingArticle: true) == "B"
            && LibraryGrouping.SectionLabel("The Beatles", ignoreLeadingArticle: false) == "T",
            "a leading article is skipped only where the list sorts without it");
        Ensure(LibraryGrouping.SectionLabel("éclair", true) == "E"
            && LibraryGrouping.SectionLabel("Øresund", true) == "Ø"
            && LibraryGrouping.SectionLabel("ß", true) == "ß",
            "accented letters are filed under their base letter in upper case");
        Ensure(LibraryGrouping.SectionLabel("99 Problems", true) == "#"
            && LibraryGrouping.SectionLabel("(What's the Story)", true) == "#"
            && LibraryGrouping.SectionLabel("  ", true) == "#"
            && LibraryGrouping.SectionLabel(null, true) == "#"
            && LibraryGrouping.SectionLabel("😀 Mood", true) == "#",
            "titles starting with a digit, symbol, or nothing are filed under #");
        Ensure(LibraryGrouping.SectionLabel("𝔄lpha", true) == "𝔄",
            "a letter outside the basic plane is read whole");
        Ensure(LibraryGrouping.SectionLabel("étude", true) == "E",
            "a decomposed accent is filed under its base letter");
        // A tag iTunes read in the wrong UTF-16 byte order starts with the noncharacter U+FFFE,
        // which string.Normalize rejects.
        Ensure(LibraryGrouping.SectionLabel("￾倀攀", true) == "#"
            && LibraryGrouping.SectionLabel("\uD800abc", true) == "#"
            && LibraryGrouping.SectionLabel("\uDC00", false) == "#",
            "a title in the wrong byte order or with a lone surrogate is filed under # without throwing");

        LibraryCollection Named(string title) => new(title, title, "", 1, "");
        string[] titles = ["Abba", "the Avalanches", "Æther", "Björk", "Blur", "10cc", "Zappa", "Air"];
        LibraryCollection[] artists = titles.Select(Named).OrderBy(artist => artist.Title, LibraryGrouping.TitleOrder).ToArray();
        IReadOnlyList<LibrarySection> sections = LibraryGrouping.Sections(artists, ignoreLeadingArticle: true);
        Ensure(sections.Select(section => section.Label).Distinct().Count() == sections.Count
            && sections.Zip(sections.Skip(1)).All(pair => pair.First.Offset < pair.Second.Offset),
            "each letter is listed once, in the list's order");
        Ensure(sections.All(section => LibraryGrouping.SectionLabel(artists[section.Offset].Title, true)
                == section.Label),
            "each section starts at a title filed under its letter");
        Ensure(sections.Any(section => section.Label == "B"
                && artists[section.Offset].Title == "Björk"),
            "a section starts at its first title");
        Ensure(LibraryGrouping.Sections([], true).Count == 0, "an empty list has no sections");

        string[] genreTitles = ["Jazz", "Pop", "￾縀", "Rock"];
        string[] genreLetters = ["J", "P", "R"];
        LibraryCollection[] genres = genreTitles.Select(Named)
            .OrderBy(genre => genre.Title, LibraryGrouping.TitleOrder).ToArray();
        IReadOnlyList<LibrarySection> genreSections = LibraryGrouping.Sections(genres, true);
        Ensure(genreLetters.All(letter => genreSections.Any(section => section.Label == letter)),
            "a malformed title does not stop the rest of the list from being indexed");

        LibraryCollection[] ideographs = Enumerable.Range(0, LibraryGrouping.MaxSections + 1)
            .Select(index => Named(char.ConvertFromUtf32(0x4E00 + index))).ToArray();
        Ensure(LibraryGrouping.Sections(ideographs, false).Count == 0
            && LibraryGrouping.Sections(ideographs[..LibraryGrouping.MaxSections], false).Count
                == LibraryGrouping.MaxSections,
            "a list with more letters than an index can show has no index");

        LibraryCollectionPage albums = CollectionAlbums.Page(tracks, "", 60, 60, "r1");
        Ensure(albums.Sections is [{ Label: "A", Offset: 0 }],
            "every page of an artist's albums carries the index of the whole list");
        LibraryCollectionPage demoPlaylists = DemoLibrary.GetCollections(
            DemoLibrary.CreateGroupingTracks(), "playlists", "", 0, 40);
        Ensure(demoPlaylists.Sections is [{ Label: "A", Offset: 0 }, { Label: "N", Offset: 1 }],
            "playlists are indexed by their names");
    }

}
