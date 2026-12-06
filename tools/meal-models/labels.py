"""Food-101 class -> carbs/100 g, GI and serving for the dish descriptor.

A class naming a FoodSeed row takes that row's carbs and GI, read from FoodSeed.kt at build time.
Other classes carry their own USDA-FDC-style carbs/100 g and no GI. Servings: plated grams.
"""

import re
from pathlib import Path

SEED = Path(__file__).resolve().parents[2] / "data/src/main/kotlin/com/t1dm/data/meals/FoodSeed.kt"

# class: (display, ref (name, brand), own carbs/100 g, own GI, serving g); ethz/food101 id order
FOOD101 = {
    "apple_pie": ("Apple pie", None, 34.0, None, 125),
    "baby_back_ribs": ("Baby back ribs", None, 6.0, None, 250),
    "baklava": ("Baklava", None, 38.0, None, 60),
    "beef_carpaccio": ("Beef carpaccio", None, 1.0, None, 100),
    "beef_tartare": ("Beef tartare", None, 2.0, None, 150),
    "beet_salad": ("Beet salad", None, 8.0, None, 150),
    "beignets": ("Beignets", None, 45.0, None, 80),
    "bibimbap": ("Bibimbap", None, 20.0, None, 450),
    "bread_pudding": ("Bread pudding", None, 28.0, None, 150),
    "breakfast_burrito": ("Breakfast burrito", None, 22.0, None, 220),
    "bruschetta": ("Bruschetta", None, 30.0, None, 100),
    "caesar_salad": ("Caesar salad", None, 7.0, None, 200),
    "cannoli": ("Cannoli", None, 36.0, None, 80),
    "caprese_salad": ("Caprese salad", None, 3.0, None, 200),
    "carrot_cake": ("Carrot cake", None, 50.0, None, 110),
    "ceviche": ("Ceviche", None, 5.0, None, 200),
    "cheesecake": ("Cheesecake", ("Cheesecake", None), None, None, 125),
    "cheese_plate": ("Cheese plate", None, 6.0, None, 120),
    "chicken_curry": ("Chicken curry with rice", None, 15.0, None, 400),
    "chicken_quesadilla": ("Chicken quesadilla", ("Quesadilla", None), None, None, 180),
    "chicken_wings": ("Chicken wings", None, 3.0, None, 200),
    "chocolate_cake": ("Chocolate cake", None, 52.0, 38.0, 100),
    "chocolate_mousse": ("Chocolate mousse", None, 22.0, None, 100),
    "churros": ("Churros", None, 45.0, None, 80),
    "clam_chowder": ("Clam chowder", None, 8.0, None, 250),
    "club_sandwich": ("Club sandwich", ("Club sandwich", None), None, None, 250),
    "crab_cakes": ("Crab cakes", None, 9.0, None, 120),
    "creme_brulee": ("Creme brulee", None, 25.0, None, 120),
    "croque_madame": ("Croque madame", None, 20.0, None, 250),
    "cup_cakes": ("Cupcakes", ("Cupcake", None), None, None, 70),
    "deviled_eggs": ("Deviled eggs", None, 1.0, None, 100),
    "donuts": ("Doughnut", ("Doughnut", "glazed"), None, None, 70),
    "dumplings": ("Dumplings", ("Steamed dumplings", None), None, None, 150),
    "edamame": ("Edamame", ("Edamame", "cooked"), None, None, 100),
    "eggs_benedict": ("Eggs benedict", None, 12.0, None, 250),
    "escargots": ("Escargots", None, 2.0, None, 100),
    "falafel": ("Falafel", ("Falafel", None), None, None, 100),
    "filet_mignon": ("Filet mignon", None, 0.0, None, 200),
    "fish_and_chips": ("Fish and chips", ("Fish and chips", None), None, None, 350),
    "foie_gras": ("Foie gras", None, 4.0, None, 60),
    "french_fries": ("French fries", ("French fries", None), None, None, 120),
    "french_onion_soup": ("French onion soup", None, 8.0, None, 300),
    "french_toast": ("French toast", ("French toast", None), None, None, 150),
    "fried_calamari": ("Fried calamari", None, 15.0, None, 150),
    "fried_rice": ("Fried rice", ("Fried rice", None), None, None, 300),
    "frozen_yogurt": ("Frozen yogurt", ("Frozen yogurt", None), None, None, 150),
    "garlic_bread": ("Garlic bread", None, 42.0, None, 80),
    "gnocchi": ("Gnocchi", ("Gnocchi", None), None, None, 250),
    "greek_salad": ("Greek salad", None, 5.0, None, 250),
    "grilled_cheese_sandwich": ("Grilled cheese", ("Grilled cheese sandwich", None), None, None, 150),
    "grilled_salmon": ("Grilled salmon", None, 0.0, None, 200),
    "guacamole": ("Guacamole", ("Guacamole", None), None, None, 100),
    "gyoza": ("Gyoza", None, 25.0, None, 150),
    "hamburger": ("Hamburger", None, 22.0, None, 230),
    "hot_and_sour_soup": ("Hot and sour soup", None, 6.0, None, 300),
    "hot_dog": ("Hot dog", ("Hot dog", "with bun"), None, None, 100),
    "huevos_rancheros": ("Huevos rancheros", None, 12.0, None, 300),
    "hummus": ("Hummus", ("Hummus", None), None, None, 100),
    "ice_cream": ("Ice cream", ("Ice cream", "vanilla"), None, None, 130),
    "lasagna": ("Lasagna", ("Lasagna", "beef"), None, None, 300),
    "lobster_bisque": ("Lobster bisque", None, 6.0, None, 250),
    "lobster_roll_sandwich": ("Lobster roll", None, 20.0, None, 200),
    "macaroni_and_cheese": ("Mac and cheese", ("Macaroni & cheese", None), None, None, 250),
    "macarons": ("Macarons", None, 60.0, None, 40),
    "miso_soup": ("Miso soup", ("Miso soup", None), None, None, 250),
    "mussels": ("Mussels", None, 4.0, None, 300),
    "nachos": ("Nachos", ("Nachos", None), None, None, 200),
    "omelette": ("Omelette", None, 2.0, None, 180),
    "onion_rings": ("Onion rings", ("Onion rings", None), None, None, 120),
    "oysters": ("Oysters", None, 5.0, None, 120),
    "pad_thai": ("Pad thai", ("Pad thai", None), None, None, 350),
    "paella": ("Paella", ("Paella", None), None, None, 350),
    "pancakes": ("Pancakes", ("Pancakes", None), None, None, 200),
    "panna_cotta": ("Panna cotta", None, 20.0, None, 120),
    "peking_duck": ("Peking duck", None, 10.0, None, 250),
    "pho": ("Pho", ("Pho", None), None, None, 300),
    "pizza": ("Pizza", ("Pizza", "cheese & tomato"), None, None, 200),
    "pork_chop": ("Pork chop", None, 0.0, None, 200),
    "poutine": ("Poutine", None, 25.0, None, 300),
    "prime_rib": ("Prime rib", None, 0.0, None, 250),
    "pulled_pork_sandwich": ("Pulled pork sandwich", None, 20.0, None, 250),
    "ramen": ("Ramen", ("Ramen soup", None), None, None, 500),
    "ravioli": ("Ravioli", ("Ravioli", "cheese"), None, None, 250),
    "red_velvet_cake": ("Red velvet cake", None, 50.0, None, 110),
    "risotto": ("Risotto", ("Risotto", None), None, None, 300),
    "samosa": ("Samosa", ("Samosa", None), None, None, 100),
    "sashimi": ("Sashimi", None, 0.0, None, 150),
    "scallops": ("Scallops", None, 5.0, None, 150),
    "seaweed_salad": ("Seaweed salad", None, 10.0, None, 100),
    "shrimp_and_grits": ("Shrimp and grits", None, 12.0, None, 350),
    "spaghetti_bolognese": ("Spaghetti bolognese", ("Spaghetti bolognese", None), None, None, 350),
    "spaghetti_carbonara": ("Spaghetti carbonara", ("Spaghetti carbonara", None), None, None, 300),
    "spring_rolls": ("Spring rolls", ("Spring roll", "fried"), None, None, 120),
    "steak": ("Steak", None, 0.0, None, 250),
    "strawberry_shortcake": ("Strawberry shortcake", None, 35.0, None, 150),
    "sushi": ("Sushi", ("Sushi", "salmon roll"), None, None, 200),
    "tacos": ("Tacos", ("Taco", "beef"), None, None, 200),
    "takoyaki": ("Takoyaki", None, 22.0, None, 150),
    "tiramisu": ("Tiramisu", None, 30.0, None, 120),
    "tuna_tartare": ("Tuna tartare", None, 3.0, None, 150),
    "waffles": ("Waffles", ("Waffles", None), None, None, 150),
}

_ROW = re.compile(r'FoodSeedRow\("([^"]+)",\s*(null|"[^"]*"),\s*([\d.]+),\s*(null|[\d.]+),')


def seed_rows(path: Path = SEED) -> dict:
    rows = {}
    for name, brand, carbs, gi in _ROW.findall(path.read_text()):
        key = (name, None if brand == "null" else brand.strip('"'))
        rows[key] = (float(carbs), None if gi == "null" else float(gi))
    return rows


def labels(classes: list[str]) -> list[dict]:
    """One entry per class, in model output order; a missing FoodSeed ref is an error."""
    seed = seed_rows()
    out = []
    for c in classes:
        display, ref, carbs, gi, serving = FOOD101[c]
        if ref is not None:
            if ref not in seed:
                raise KeyError(f"{c}: FoodSeed has no row {ref}")
            carbs, gi = seed[ref]
        out.append({"name": display, "carbs_per_100g": carbs, "gi": gi, "serving_g": float(serving)})
    return out


if __name__ == "__main__":
    ls = labels(list(FOOD101))
    print(len(ls), "labels;", sum(1 for v in FOOD101.values() if v[1]), "from FoodSeed")
